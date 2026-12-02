package net.parz.license;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.ProfileKeyPair;
import net.minecraft.world.entity.player.ProfilePublicKey;
import net.parz.ParzClient;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * /pz newkey: the owner of Parz makes a new key in the game. The check of the name here only decides who is offered the
 * command; what protects the key is the registry. It takes a new key only with what Mojang has signed for the owner's
 * account: the key every account gets for signing chat messages, and the profile with the account's ID and name. The
 * request is signed with that chat key, which only the game that is logged in to the account has. The login token is
 * not sent anywhere. Another account, a typed-in name or a custom name can't pass this, and neither can a changed mod.
 */
public final class KeyMaker {
	/** The Minecraft account that owns the key. The registry has its own copy of this name (ADMIN_NAME). */
	private static String owner = "cattgoofy";
	/** What proves who makes the key. */
	private static Supplier<CompletableFuture<Account>> account = KeyMaker::accountOfTheGame;
	/** Letters and digits that can't be mixed up (no I, O, 0, 1): 20 of 32 = 100 bits. */
	private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final AtomicBoolean busy = new AtomicBoolean();

	/** What came of it: the new key, or why there is none (then key is null, unless it may have arrived anyway). */
	public record Result(String key, String problem) {
	}

	/**
	 * The account that is logged in: its ID, its chat key (with Mojang's signature on it and the time it expires) and
	 * its profile as Mojang signed it.
	 */
	private record Account(UUID id, PrivateKey privateKey, byte[] publicKey, long expiresAt, byte[] keySignature,
			String textures, String texturesSignature) {
	}

	/** Something that stops a new key, in words for the player. */
	private static final class Problem extends RuntimeException {
		Problem(String message) {
			super(message);
		}
	}

	private KeyMaker() {
	}

	/** True if the account that is logged in is the owner's. The name shown by Parz (custom names) plays no part. */
	public static boolean allowed() {
		Minecraft client = Minecraft.getInstance();
		return client != null && client.getUser() != null && owner.equalsIgnoreCase(client.getUser().getName());
	}

	public static String owner() {
		return owner;
	}

	/** Makes a new key and has the registry take it; the answer comes when that is done. */
	public static CompletableFuture<Result> make() {
		if (!allowed()) {
			return CompletableFuture.completedFuture(new Result(null, "Only " + owner + " can make a new key."));
		}
		if (!busy.compareAndSet(false, true)) {
			return CompletableFuture.completedFuture(new Result(null, "A new key is already being made."));
		}
		CompletableFuture<Account> who;
		try {
			who = account.get(); // asked on the game thread, answered later
		} catch (RuntimeException e) {
			who = CompletableFuture.failedFuture(e);
		}
		return who.thenApplyAsync(KeyMaker::send)
				.exceptionally(KeyMaker::failed)
				.whenComplete((result, error) -> busy.set(false));
	}

	private static Result failed(Throwable error) {
		for (Throwable cause = error; cause != null; cause = cause.getCause()) {
			if (cause instanceof Problem) {
				return new Result(null, cause.getMessage());
			}
		}
		ParzClient.LOGGER.warn("Could not make a new key", error);
		return new Result(null, "The new key could not be made. Restart Minecraft and try again.");
	}

	private static Result send(Account who) {
		String key = newKey();
		String fingerprint = License.fingerprintOf(key);
		byte[] random = new byte[16];
		RANDOM.nextBytes(random);
		String nonce = HexFormat.of().formatHex(random);
		long time = System.currentTimeMillis();
		Base64.Encoder base64 = Base64.getEncoder();

		JsonObject body = new JsonObject();
		body.addProperty("fingerprint", fingerprint);
		body.addProperty("nonce", nonce);
		body.addProperty("time", time);
		body.addProperty("uuid", who.id().toString().replace("-", ""));
		body.addProperty("publicKey", base64.encodeToString(who.publicKey()));
		body.addProperty("expiresAt", who.expiresAt());
		body.addProperty("keySignature", base64.encodeToString(who.keySignature()));
		JsonObject textures = new JsonObject();
		textures.addProperty("value", who.textures());
		textures.addProperty("signature", who.texturesSignature());
		body.add("textures", textures);
		try {
			// the signature belongs to this very request: it can't be used for any other key
			Signature signature = Signature.getInstance("SHA256withRSA");
			signature.initSign(who.privateKey());
			signature.update(("parz-newkey\n" + fingerprint + "\n" + nonce + "\n" + time).getBytes(StandardCharsets.UTF_8));
			body.addProperty("signature", base64.encodeToString(signature.sign()));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
		try {
			HttpResponse<String> response = http().send(HttpRequest.newBuilder(URI.create(License.registry()))
					.timeout(Duration.ofSeconds(20))
					.header("User-Agent", "ParzMod")
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(), HttpResponse.BodyHandlers.ofString());
			JsonObject answer;
			try {
				answer = JsonParser.parseString(response.body()).getAsJsonObject();
			} catch (RuntimeException e) {
				return new Result(null, "The registry did not understand the request (" + response.statusCode() + ").");
			}
			if (response.statusCode() != 200 || !answer.has("number")) {
				return new Result(null, answer.has("error") ? answer.get("error").getAsString()
						: "The registry refused the new key (" + response.statusCode() + ").");
			}
			License.made(answer.get("number").getAsLong(), fingerprint, key);
			return new Result(key, null);
		} catch (IOException e) {
			ParzClient.LOGGER.warn("No answer of the registry to the new key", e);
			// it may have arrived: the key must not get lost then
			return new Result(key, "The registry did not answer, so the new key may or may not count. If Parz asks for "
					+ "a new key, it is this one.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return new Result(null, "Making the key was interrupted.");
		}
	}

	/** The chat key the game got from Mojang, and the signed profile of the account. */
	private static CompletableFuture<Account> accountOfTheGame() {
		Minecraft client = Minecraft.getInstance();
		UUID id = client.getUser().getProfileId();
		return client.getProfileKeyPairManager().prepareKeyPair().orTimeout(20, TimeUnit.SECONDS).thenApplyAsync(found -> {
			ProfileKeyPair pair = found.orElseThrow(() -> new Problem(
					"Your game has no signed key from Mojang. Restart Minecraft and try again."));
			ProfilePublicKey.Data signed = pair.publicKey().data();
			JsonObject textures = signedProfile(id);
			return new Account(id, pair.privateKey(), signed.key().getEncoded(), signed.expiresAt().toEpochMilli(),
					signed.keySignature(), textures.get("value").getAsString(), textures.get("signature").getAsString());
		});
	}

	/** The "textures" entry of the account's profile, with Mojang's signature. */
	private static JsonObject signedProfile(UUID id) {
		String refused = "Mojang did not send your profile. Wait a minute and try again.";
		try {
			HttpResponse<String> response = http().send(HttpRequest.newBuilder(URI.create(
							"https://sessionserver.mojang.com/session/minecraft/profile/" + id.toString().replace("-", "")
									+ "?unsigned=false"))
					.timeout(Duration.ofSeconds(15))
					.header("User-Agent", "ParzMod")
					.GET().build(), HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() == 200) {
				for (JsonElement element : JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("properties")) {
					JsonObject property = element.getAsJsonObject();
					if (property.get("name").getAsString().equals("textures") && property.has("signature")) {
						return property;
					}
				}
			}
			throw new Problem(refused);
		} catch (IOException e) {
			ParzClient.LOGGER.warn("Could not load the signed profile", e);
			throw new Problem(refused);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Problem("Making the key was interrupted.");
		}
	}

	private static HttpClient http() {
		return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
	}

	private static String newKey() {
		StringBuilder key = new StringBuilder("PARZ");
		for (int i = 0; i < 20; i++) {
			if (i % 5 == 0) {
				key.append('-');
			}
			key.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return key.toString();
	}
}
