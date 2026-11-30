package net.parz.license;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.parz.ParzClient;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * /pz newkey: the owner of Parz makes a new key in the game. The check of the name here only decides who is offered the
 * command; what protects the key is the registry. Before it takes a new key, the game proves to Mojang that it is
 * logged in to the account, the same way as when it joins an online server (the login token goes to Mojang only), and
 * the registry asks Mojang whether the owner's account did that. Another account, a typed-in name or a custom name
 * can't pass this, and neither can a changed mod.
 */
public final class KeyMaker {
	/** The Minecraft account that owns the key. The registry has its own copy of this name (ADMIN_NAME). */
	private static String owner = "Pay2Loze";
	/** Tells Mojang that this account "joins" the server with this ID. */
	private static Consumer<String> join = KeyMaker::joinAtMojang;
	/** Letters and digits that can't be mixed up (no I, O, 0, 1): 20 of 32 = 100 bits. */
	private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final AtomicBoolean busy = new AtomicBoolean();

	/** What came of it: the new key, or why there is none (then key is null, unless it may have arrived anyway). */
	public record Result(String key, String problem) {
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
		return CompletableFuture.supplyAsync(KeyMaker::makeNow).whenComplete((result, error) -> busy.set(false));
	}

	private static Result makeNow() {
		String key = newKey();
		String fingerprint = License.fingerprintOf(key);
		byte[] random = new byte[16];
		RANDOM.nextBytes(random);
		String nonce = HexFormat.of().formatHex(random);
		try {
			// the ID belongs to this very request: it can't be used for any other key
			join.accept(sha1("parz-newkey:" + fingerprint + ":" + nonce));
		} catch (RuntimeException e) {
			ParzClient.LOGGER.warn("Mojang did not accept the login for a new key", e);
			return new Result(null, "Mojang did not accept your login. Restart Minecraft and try again.");
		}
		JsonObject body = new JsonObject();
		body.addProperty("fingerprint", fingerprint);
		body.addProperty("nonce", nonce);
		try {
			HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
			HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(License.registry()))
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

	/** The call the game makes before it joins an online server. Its class has another name in 26.2 than in 26.3. */
	private static void joinAtMojang(String serverId) {
		Minecraft client = Minecraft.getInstance();
		User user = client.getUser();
		Object sessions = client.services().sessionService();
		try {
			sessions.getClass().getMethod("joinServer", java.util.UUID.class, String.class, String.class)
					.invoke(sessions, user.getProfileId(), user.getAccessToken(), serverId);
		} catch (InvocationTargetException e) {
			throw new IllegalStateException(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String sha1(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every Java has SHA-1
		}
	}
}
