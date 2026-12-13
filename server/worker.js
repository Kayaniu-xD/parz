// Parz registry: a tiny Cloudflare Worker that remembers which Minecraft accounts run Parz right now, how
// they want their name to look and how they chose to show their armor (a head and colors).
//
//   POST /register   {"name": "Pay2Loze", "uuid": "<uuid>", "format": "<name format, optional>",
//                      "armor": "<head texture>|<chest>|<legs>|<feet>, optional"}      -> remembered 7 minutes
//   GET  /users       -> {"users": [...], "formats": {...}, "armors": {"Pay2Loze": "<head>|ff5555||"}}
//   POST /looks       {"name", "uuid", "looks": {"items": {...}, "armor": {...}}}   looks of single items and armor
//                      pieces (by the ID of the item), kept 30 days; without any entry the player's looks are deleted
//   GET  /looks       -> {"players": [{"uuid", "name", "v", "t"}]}   whose looks there are, v changes with them
//   GET  /looks/<uuid> -> {"items": {...}, "armor": {...}}
//   GET  /key         -> {"number": 1, "fingerprint": "<SHA-256>"}   which key unlocks the mod right now: the newer one
//                      of wrangler.toml (written by "gradlew newKey") and of the storage (written by POST /key)
//   POST /key         a new key, made in the game with /pz newkey; only for the Minecraft account ADMIN_NAME, proven
//                      by what Mojang has signed for that account (see makeKey)
//   POST /userkey     {"discordId", "discordName", "fingerprint"}   a personal key of a player, made by the Discord bot
//                      with /newkey; only with the secret BOT_SECRET (Authorization: Bearer ...). A player has one key:
//                      a new one replaces the old one. Only the fingerprint is stored, never the key.
//   POST /userkey/check {"fingerprint"} -> {"valid": true|false}   asked by the mod for the key the player entered
//   POST /userkey/data/get {"fingerprint"} -> {"data": {...}|null, "at"}   the custom names saved for this personal key
//   POST /userkey/data/put {"fingerprint","data"} -> {"ok": true, "at"}    saves them (max 60 KB); /newkey takes them along
//   POST /userkey/clear   every personal key made so far stops working (the bot's /clearkeys, same secret as /userkey);
//                      one write of the time: a key counts only if it was made after it
//
// The mod registers itself every 3 minutes while you are in a world (and at once when you change your name
// format or armor) and reads the list every minute. The Worker keeps the list in memory for 30 seconds, so it does
// not list the storage for every request. Stored: the name, the UUID, the name format (a short
// list of colored text pieces) and the armor (the texture hash of a head and three 6-digit colors), nothing else (no IP address, no server, no chat). Entries
// disappear by themselves after 7 minutes without a new registration.

const TTL_SECONDS = 420;
const MAX_FORMAT = 700; // KV metadata is limited to 1024 bytes in total
// "<head texture hash, up to 64 hex>|<chest>|<legs>|<feet>", every part may be empty; a color is 6 hex digits or
// ~name for an animated dye (~aurora)
const ARMOR_PATTERN = /^[0-9a-f]{0,64}\|(?:[0-9a-f]{0,6}|~[a-z_]{1,24})\|(?:[0-9a-f]{0,6}|~[a-z_]{1,24})\|(?:[0-9a-f]{0,6}|~[a-z_]{1,24})$/;

// Cloudflare counts every listing of the storage, so the finished answer of /users is remembered for a short time.
// Every instance of the Worker has its own copy; a change shows up at most this much later.
const LIST_CACHE_MS = 30_000;
let cached = null; // { body, at }

// The answer of /users, read from the storage.
async function readUsers(env) {
	const users = [];
	const formats = {};
	const armors = {};
	let cursor;
	for (let page = 0; page < 10; page++) {
		const result = await env.USERS.list({ prefix: "u:", cursor });
		for (const key of result.keys) {
			if (key.metadata && key.metadata.name) {
				users.push(key.metadata.name);
				if (key.metadata.format) {
					formats[key.metadata.name] = key.metadata.format;
				}
				if (key.metadata.armor) {
					armors[key.metadata.name] = key.metadata.armor;
				}
			}
		}
		if (result.list_complete) {
			break;
		}
		cursor = result.cursor;
	}
	return JSON.stringify({ users, formats, armors });
}

const LOOKS_TTL_SECONDS = 30 * 24 * 60 * 60;
const MAX_LOOKS_BYTES = 64 * 1024;
const MAX_ENTRIES = 200;
const ITEM_UUID = /^[0-9a-fA-F-]{32,36}$/;
const SKYBLOCK_ID = /^[A-Za-z0-9_:;\-]{1,64}$/;
const MODEL = /^[a-z0-9_.\-]{1,64}:[a-z0-9_.\/\-]{1,128}$/;
const HEAD = /^[0-9a-f]{20,64}$/;
const COLOR = /^(?:[0-9a-f]{6}|~[a-z_]{1,24})$/;
let cachedLooks = null; // { body, at }

const isObject = (value) => value !== null && typeof value === "object" && !Array.isArray(value);

// A name as [[text, color, formats], ...], or null.
function cleanName(name) {
	if (!Array.isArray(name) || name.length === 0 || name.length > 120) {
		return null;
	}
	let length = 0;
	const runs = [];
	for (const run of name) {
		if (!Array.isArray(run) || typeof run[0] !== "string" || !Number.isInteger(run[1]) || !Number.isInteger(run[2])) {
			return null;
		}
		length += run[0].length;
		runs.push([run[0], Math.max(-1, Math.min(0xffffff, run[1])), run[2] & 31]);
	}
	return length > 120 ? null : runs;
}

// Only the known fields with valid values are kept.
function cleanLooks(looks) {
	const items = {};
	const armor = {};
	if (isObject(looks) && isObject(looks.items)) {
		for (const [uuid, item] of Object.entries(looks.items).slice(0, MAX_ENTRIES)) {
			if (!ITEM_UUID.test(uuid) || !isObject(item)) {
				continue;
			}
			const entry = {};
			if (typeof item.model === "string" && MODEL.test(item.model)) entry.model = item.model;
			if (typeof item.head === "string" && HEAD.test(item.head)) entry.head = item.head;
			if (typeof item.glint === "boolean") entry.glint = item.glint;
			const name = cleanName(item.name);
			if (name) entry.name = name;
			if (Object.keys(entry).length === 0) {
				continue;
			}
			if (typeof item.id === "string" && SKYBLOCK_ID.test(item.id)) entry.id = item.id;
			items[uuid] = entry;
		}
	}
	if (isObject(looks) && isObject(looks.armor)) {
		for (const [uuid, piece] of Object.entries(looks.armor).slice(0, MAX_ENTRIES)) {
			if (!ITEM_UUID.test(uuid) || !isObject(piece)) {
				continue;
			}
			const entry = {};
			if (typeof piece.head === "string" && HEAD.test(piece.head)) entry.head = piece.head;
			if (typeof piece.color === "string" && COLOR.test(piece.color)) entry.color = piece.color;
			if (Object.keys(entry).length > 0) armor[uuid] = entry;
		}
	}
	return { items, armor };
}

async function saveLooks(request, env) {
	const text = await request.text();
	if (text.length > MAX_LOOKS_BYTES) {
		return new Response("too large", { status: 413 });
	}
	let body;
	try {
		body = JSON.parse(text);
	} catch (e) {
		return new Response("bad json", { status: 400 });
	}
	const name = String((body && body.name) || "");
	const uuid = String((body && body.uuid) || "").replace(/-/g, "").toLowerCase();
	if (!/^[A-Za-z0-9_]{1,16}$/.test(name) || !/^[0-9a-f]{32}$/.test(uuid)) {
		return new Response("bad data", { status: 400 });
	}
	const looks = cleanLooks(body.looks);
	if (Object.keys(looks.items).length === 0 && Object.keys(looks.armor).length === 0) {
		await env.USERS.delete("l:" + uuid);
		return new Response("ok");
	}
	const value = JSON.stringify(looks);
	const digest = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(value));
	const version = [...new Uint8Array(digest)].slice(0, 8).map((b) => b.toString(16).padStart(2, "0")).join("");
	await env.USERS.put("l:" + uuid, value, { expirationTtl: LOOKS_TTL_SECONDS, metadata: { name, v: version, t: Date.now() } });
	return new Response("ok");
}

// The list of the players who share looks.
async function readLookList(env) {
	const players = [];
	let cursor;
	for (let page = 0; page < 10; page++) {
		const result = await env.USERS.list({ prefix: "l:", cursor });
		for (const key of result.keys) {
			if (key.metadata && key.metadata.name) {
				players.push({ uuid: key.name.slice(2), name: key.metadata.name, v: key.metadata.v, t: key.metadata.t });
			}
		}
		if (result.list_complete) {
			break;
		}
		cursor = result.cursor;
	}
	return JSON.stringify({ players });
}

// ---- the key of the mod --------------------------------------------------------------------

const answerKey = (status, body) => new Response(JSON.stringify(body), {
	status,
	headers: { "content-type": "application/json", "cache-control": "no-store" }
});

async function currentKey(env) {
	const set = { number: Number(env.KEY_NUMBER), fingerprint: env.KEY_FINGERPRINT };
	const made = await env.USERS.get("key:current", { type: "json", cacheTtl: 60 });
	return made && made.number > set.number ? made : set;
}

// The public keys Mojang signs with (https://api.minecraftservices.com/publickeys, read on 2026-11-30). Mojang
// refuses requests from Cloudflare, so the Worker never asks Mojang anything: it only checks signatures. If Mojang
// changes these keys, /pz newkey says that a signature is not valid: load the lists again then.
// playerCertificateKeys: they sign the key every account gets for chat messages
const MOJANG_PLAYER_KEYS = [
	"MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAylB4B6m5lz7jwrcFz6Fd/fnfUhcvlxsTSn5kIK/2aGG1C3kMy4VjhwlxF6BFUSnfxhNswPjh3ZitkBxEAFY25uzkJFRwHwVA9mdwjashXILtR6OqdLXXFVyUPIURLOSWqGNBtb08EN5fMnG8iFLgEJIBMxs9BvF3s3/FhuHyPKiVTZmXY0WY4ZyYqvoKR+XjaTRPPvBsDa4WI2u1zxXMeHlodT3lnCzVvyOYBLXL6CJgByuOxccJ8hnXfF9yY4F0aeL080Jz/3+EBNG8RO4ByhtBf4Ny8NQ6stWsjfeUIvH7bU/4zCYcYOq4WrInXHqS8qruDmIl7P5XXGcabuzQstPf/h2CRAUpP/PlHXcMlvewjmGU6MfDK+lifScNYwjPxRo4nKTGFZf/0aqHCh/EAsQyLKrOIYRE0lDG3bzBh8ogIMLAugsAfBb6M3mqCqKaTMAf/VAjh5FFJnjS+7bE+bZEV0qwax1CEoPPJL1fIQjOS8zj086gjpGRCtSy9+bTPTfTR/SJ+VUB5G2IeCItkNHpJX2ygojFZ9n5Fnj7R9ZnOM+L8nyIjPu3aePvtcrXlyLhH/hvOfIOjPxOlqW+O5QwSFP4OEcyLAUgDdUgyW36Z5mB285uKW/ighzZsOTevVUG2QwDItObIV6i8RCxFbN2oDHyPaO5j1tTaBNyVt8CAwEAAQ==",
	"MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAt4t9NPuu7cktclnaH7eZj0omkLcJHeLz5MKsyJEntHZ0INtuBjSSul3Pp3pBeJN8k3ADdcdBLUN90bcAi7WsQqTx3Ft363q3W7TbM8j2iTEdp/0uVspoRt/DP1tkaWFs/w2WwUv9jbVoBUzfUc4pSTIxRwdjmqjZQfvjwKNDbOx3IhP2H0WXodbISejPi1wBZqNW4m1rnZAXp/EpUguxA8mobCa4vUCBkyFDyXdl69/wUSJHyCPmgcMJ364OlAhIqtwVPShBZObvrK/f0BYk6ShJD3N7TFDatSYsIIdcTKRknaIm91s+EsMrdB9U4Yw+ZJ/pyCB4S3vk8zfDCnb0DWIxYH3/EMzaxl77djmTmMzi/JDITup5z3jfWtRZmrAhU2/+W5IO5hEpo3/bCS9PXIY5xb41Lmp2ZO8dXKtyD66Chchy0W129n8vPl2GIruOdrxsjZAHnneyAb9jm0uaGaphwnEnuecX/qgHY6ZMtayvLLsPst8PO6R1vufMy8WqjK+j7LnC1krL7CPDg0NEhyQTmw5l+NCNjSlvB1juM9V4PARg0bYCOkGXm7ydRCjSSH8CJXZpwnd5cBB5WKAX3KPzutRgMi/LFwNSMZzFuUyXaYOZPpD259yqph1LmGqegEdDriACVU+dVEONFMm8eIuBofe7ljmsAFKW9BINwK0CAwEAAQ=="
];
// profilePropertyKeys: they sign the profile of an account (its ID and name, with the skin)
const MOJANG_PROFILE_KEYS = [
	"MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAylB4B6m5lz7jwrcFz6Fd/fnfUhcvlxsTSn5kIK/2aGG1C3kMy4VjhwlxF6BFUSnfxhNswPjh3ZitkBxEAFY25uzkJFRwHwVA9mdwjashXILtR6OqdLXXFVyUPIURLOSWqGNBtb08EN5fMnG8iFLgEJIBMxs9BvF3s3/FhuHyPKiVTZmXY0WY4ZyYqvoKR+XjaTRPPvBsDa4WI2u1zxXMeHlodT3lnCzVvyOYBLXL6CJgByuOxccJ8hnXfF9yY4F0aeL080Jz/3+EBNG8RO4ByhtBf4Ny8NQ6stWsjfeUIvH7bU/4zCYcYOq4WrInXHqS8qruDmIl7P5XXGcabuzQstPf/h2CRAUpP/PlHXcMlvewjmGU6MfDK+lifScNYwjPxRo4nKTGFZf/0aqHCh/EAsQyLKrOIYRE0lDG3bzBh8ogIMLAugsAfBb6M3mqCqKaTMAf/VAjh5FFJnjS+7bE+bZEV0qwax1CEoPPJL1fIQjOS8zj086gjpGRCtSy9+bTPTfTR/SJ+VUB5G2IeCItkNHpJX2ygojFZ9n5Fnj7R9ZnOM+L8nyIjPu3aePvtcrXlyLhH/hvOfIOjPxOlqW+O5QwSFP4OEcyLAUgDdUgyW36Z5mB285uKW/ighzZsOTevVUG2QwDItObIV6i8RCxFbN2oDHyPaO5j1tTaBNyVt8CAwEAAQ==",
	"MIICIjANBgkqhkiG9w0BAQEFAAOCAg8AMIICCgKCAgEAra4Y2wu3rWEW7cDTDRRd4IvUD140Y12SaG3k4V3UwT/pDnnX5itOcYiZA0qf4VCpJDp2PifOL+Pr/ph/G9/6ZoIxkBeGENo+S7i9BqizJy9cmZocpyx+RkZaw9+frCGNLuYLrxziNWiXFACJSg2mHACR7+6NkGN8d/16/3PxMnvGSyLT7JKGUgqj1Q3oW7k+NLXR9sw6oRELOcnUvZVa2bcglv8vlcyPqqnBhydLfHI85Z5WnIYZviZ3Bb4dv5Fme726BGOtEY7kz40RfiwjT3xYKYKPJUS3/crPX6eugmWyrWdddKaePrW88bp17Z5NIStlJ5KJJk4coha8O+P7onDqmbHwLqPTeR51njkgZ+DJWT6fz8ku9OWQn6I/FxqN14iYIghDJijmKvEwsI7FJ5X2ttPXEvBYLmpj2j0lQQcUIqH7hkiZ+mCW0GYawJgbAeNAraM9sP+76MyAGITtAsXv1IQmah+7OeDJOToG2Kb1Dl0Va+HiP9MPpcnO7kbn6dqAyhNvRNmHnsUOiEcLhW9Rk7xz87IBV/cGKbUDgxu8cYY0P512DWt5+Jmr8W10FDFdLmkJt1taWxNxApM2CiFPCimk02koyLZDW9nqpWNw6qS/TOYPdz438qEuamtYUJ+u6WhBjK8xAJEAt5k3gDKX+nlTiG3N6se09D62fS8CAwEAAQ=="
];

// a request must be this fresh (the clock of the computer may be a little off)
const REQUEST_MS = 5 * 60_000;
// and the signed profile at most this old
const PROFILE_MS = 24 * 60 * 60_000;

const encode = (text) => new TextEncoder().encode(text);
const decode = (base64) => Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));

// True if one of these RSA keys made the signature over the data.
async function signedBy(keys, hash, data, signature) {
	for (const key of keys) {
		const imported = await crypto.subtle.importKey("spki", decode(key), { name: "RSASSA-PKCS1-v1_5", hash }, false, ["verify"]);
		if (await crypto.subtle.verify("RSASSA-PKCS1-v1_5", imported, signature, data)) {
			return true;
		}
	}
	return false;
}

// What Mojang signs for the chat key of an account: the account's ID, when the key expires and the key itself.
function certificate(uuid, expiresAt, publicKey) {
	const data = new Uint8Array(24 + publicKey.length);
	const view = new DataView(data.buffer);
	view.setBigUint64(0, BigInt("0x" + uuid.slice(0, 16)));
	view.setBigUint64(8, BigInt("0x" + uuid.slice(16)));
	view.setBigUint64(16, BigInt(expiresAt));
	data.set(publicKey, 24);
	return data;
}

// Anybody can send this request, and a name in it would prove nothing. Three signatures do:
//  1. Mojang signed that a certain public key belongs to the account with this ID,
//  2. Mojang signed that the account with this ID is called ADMIN_NAME,
//  3. the request itself (the new fingerprint and the time) is signed with the private key that belongs to 1, which
//     only the game that is logged in to the account has.
async function makeKey(request, env) {
	let body;
	try {
		const text = await request.text();
		body = text.length > 32 * 1024 ? null : JSON.parse(text);
	} catch (e) {
		body = null;
	}
	const admin = String(env.ADMIN_NAME || "");
	if (!isObject(body) || !admin) {
		return answerKey(400, { error: "bad request" });
	}
	if (body.signature === undefined) {
		return answerKey(400, { error: "This Parz is too old to make a key: use /pz update." });
	}
	const { fingerprint, nonce, time, uuid, expiresAt } = body;
	const base64 = (value) => typeof value === "string" && value.length > 0 && value.length <= 12000
		&& /^[A-Za-z0-9+\/]+={0,2}$/.test(value);
	if (typeof fingerprint !== "string" || !/^[0-9a-f]{64}$/.test(fingerprint) || typeof nonce !== "string"
		|| !/^[0-9a-f]{32}$/.test(nonce) || typeof uuid !== "string" || !/^[0-9a-f]{32}$/.test(uuid)
		|| !Number.isSafeInteger(time) || !Number.isSafeInteger(expiresAt) || expiresAt < 0 || !isObject(body.textures)
		|| ![body.publicKey, body.keySignature, body.signature, body.textures.value, body.textures.signature].every(base64)) {
		return answerKey(400, { error: "bad request" });
	}
	if (Math.abs(Date.now() - time) > REQUEST_MS) {
		return answerKey(403, { error: "The clock of your computer is wrong: set it and try again." });
	}
	if (expiresAt < Date.now()) {
		return answerKey(403, { error: "Your login at Mojang has expired. Restart Minecraft and try again." });
	}
	let profile;
	try {
		const publicKey = decode(body.publicKey);
		if (!await signedBy(MOJANG_PLAYER_KEYS, "SHA-1", certificate(uuid, expiresAt, publicKey), decode(body.keySignature))) {
			return answerKey(403, { error: "Mojang's signature on your login key is not valid." });
		}
		if (!await signedBy(MOJANG_PROFILE_KEYS, "SHA-1", encode(body.textures.value), decode(body.textures.signature))) {
			return answerKey(403, { error: "Mojang's signature on your profile is not valid." });
		}
		profile = JSON.parse(atob(body.textures.value));
		const message = encode(`parz-newkey\n${fingerprint}\n${nonce}\n${time}`);
		if (!await signedBy([body.publicKey], "SHA-256", message, decode(body.signature))) {
			return answerKey(403, { error: "The request is not signed by your account." });
		}
	} catch (e) {
		return answerKey(400, { error: "bad request" });
	}
	if (!isObject(profile) || profile.profileId !== uuid || String(profile.profileName).toLowerCase() !== admin.toLowerCase()) {
		return answerKey(403, { error: `Only the account ${admin} can make a new key.` });
	}
	if (!(Math.abs(Date.now() - profile.timestamp) <= PROFILE_MS)) {
		return answerKey(403, { error: "Your profile from Mojang is too old. Try again." });
	}
	// the account that did this first under this owner name stays the only one, also if the name belongs to somebody
	// else one day; a new ADMIN_NAME starts a new entry
	const ownerEntry = "key:owner:" + admin.toLowerCase();
	const owner = await env.USERS.get(ownerEntry);
	if (owner && owner !== uuid) {
		return answerKey(403, { error: "This is not the account that owns the key." });
	}
	const current = await currentKey(env);
	if (current.at && time <= current.at) {
		return answerKey(409, { error: "A newer key was made already." });
	}
	if (!owner) {
		await env.USERS.put(ownerEntry, uuid);
	}
	const number = Math.max(Math.floor(Date.now() / 1000), current.number + 1);
	await env.USERS.put("key:current", JSON.stringify({ number, fingerprint, at: time }));
	return answerKey(200, { number, fingerprint });
}

// ---- personal keys of the players (made by the Discord bot with /newkey) ---------------------

const DISCORD_ID = /^[0-9]{5,25}$/;

// the same comparison time whatever the first wrong character is
function sameText(a, b) {
	const x = encode(String(a));
	const y = encode(String(b));
	let diff = x.length ^ y.length;
	for (let i = 0; i < Math.max(x.length, y.length); i++) {
		diff |= (x[i] || 0) ^ (y[i] || 0);
	}
	return diff === 0;
}

async function readFingerprint(request, limit = 4096) {
	let body;
	try {
		const text = await request.text();
		body = text.length > limit ? null : JSON.parse(text);
	} catch (e) {
		body = null;
	}
	return isObject(body) ? body : null;
}

async function issueUserKey(request, env) {
	const secret = String(env.BOT_SECRET || "");
	if (!secret || !sameText(request.headers.get("authorization") || "", "Bearer " + secret)) {
		return answerKey(403, { error: "not allowed" });
	}
	const body = await readFingerprint(request);
	if (!body || typeof body.fingerprint !== "string" || !/^[0-9a-f]{64}$/.test(body.fingerprint)
		|| typeof body.discordId !== "string" || !DISCORD_ID.test(body.discordId)) {
		return answerKey(400, { error: "bad request" });
	}
	const name = String(body.discordName || "").slice(0, 64);
	const old = await env.USERS.get("ud:" + body.discordId);
	if (old && old !== body.fingerprint) {
		await env.USERS.delete("uk:" + old); // one key per player: the old one stops working
		// the custom names of the player go to the new key (also after /clearkeys: they are not lost)
		const names = await env.USERS.get("kd:" + old);
		if (names !== null) {
			await env.USERS.put("kd:" + body.fingerprint, names);
			await env.USERS.delete("kd:" + old);
		}
	}
	await env.USERS.put("uk:" + body.fingerprint, JSON.stringify({ discordId: body.discordId, name, at: Date.now() }));
	await env.USERS.put("ud:" + body.discordId, body.fingerprint);
	return answerKey(200, { ok: true });
}

// A personal key counts if it exists and was made after the last /clearkeys.
async function userKeyValid(env, fingerprint) {
	const found = await env.USERS.get("uk:" + fingerprint, { type: "json", cacheTtl: 60 });
	const clearedAt = Number(await env.USERS.get("ukclear", { cacheTtl: 60 })) || 0;
	return found !== null && Number(found.at) > clearedAt;
}

async function checkUserKey(request, env) {
	const body = await readFingerprint(request);
	if (!body || typeof body.fingerprint !== "string" || !/^[0-9a-f]{64}$/.test(body.fingerprint)) {
		return answerKey(400, { error: "bad request" });
	}
	return answerKey(200, { valid: await userKeyValid(env, body.fingerprint) });
}

// The custom names (name look, presets, mob names) of a player, saved for his personal key. The fingerprint is the proof:
// only the player and the registry know it.
const USER_DATA_MAX = 60000;

async function userData(request, env, save) {
	const body = await readFingerprint(request, USER_DATA_MAX + 4096);
	if (!body || typeof body.fingerprint !== "string" || !/^[0-9a-f]{64}$/.test(body.fingerprint)) {
		return answerKey(400, { error: "bad request" });
	}
	if (!(await userKeyValid(env, body.fingerprint))) {
		return answerKey(403, { error: "not a valid key" });
	}
	const entry = "kd:" + body.fingerprint;
	if (!save) {
		const stored = await env.USERS.get(entry, { type: "json" });
		return answerKey(200, { data: stored ? stored.data : null, at: stored ? stored.at : 0 });
	}
	if (!isObject(body.data) || JSON.stringify(body.data).length > USER_DATA_MAX) {
		return answerKey(400, { error: "bad data" });
	}
	const at = Date.now();
	await env.USERS.put(entry, JSON.stringify({ data: body.data, at }));
	return answerKey(200, { ok: true, at });
}

// All personal keys at once (/clearkeys of the bot): not one delete per key, only the time is written, and a key counts
// only if it was made after that.
async function clearUserKeys(request, env) {
	const secret = String(env.BOT_SECRET || "");
	if (!secret || !sameText(request.headers.get("authorization") || "", "Bearer " + secret)) {
		return answerKey(403, { error: "not allowed" });
	}
	const at = Date.now();
	await env.USERS.put("ukclear", String(at));
	return answerKey(200, { ok: true, clearedAt: at });
}

const json = (body) => new Response(body, {
	headers: { "content-type": "application/json", "cache-control": "public, max-age=30" }
});

export default {
	async fetch(request, env) {
		const url = new URL(request.url);

		if (url.pathname === "/key" && request.method === "GET") {
			const { number, fingerprint } = await currentKey(env);
			return answerKey(200, { number, fingerprint });
		}
		if (url.pathname === "/key" && request.method === "POST") {
			return makeKey(request, env);
		}

		if (url.pathname === "/userkey" && request.method === "POST") {
			return issueUserKey(request, env);
		}
		if (url.pathname === "/userkey/check" && request.method === "POST") {
			return checkUserKey(request, env);
		}
		if (url.pathname === "/userkey/data/get" && request.method === "POST") {
			return userData(request, env, false);
		}
		if (url.pathname === "/userkey/data/put" && request.method === "POST") {
			return userData(request, env, true);
		}
		if (url.pathname === "/userkey/clear" && request.method === "POST") {
			return clearUserKeys(request, env);
		}

		if (url.pathname === "/looks" && request.method === "POST") {
			return saveLooks(request, env);
		}

		if (url.pathname === "/looks" && request.method === "GET") {
			let answer = cachedLooks;
			if (!answer || Date.now() - answer.at >= LIST_CACHE_MS) {
				const at = Date.now();
				answer = cachedLooks = { body: await readLookList(env), at };
			}
			return json(answer.body);
		}

		const one = url.pathname.match(/^\/looks\/([0-9a-f]{32})$/);
		if (one && request.method === "GET") {
			const value = await env.USERS.get("l:" + one[1]);
			return value === null ? new Response("none", { status: 404 }) : json(value);
		}

		if (url.pathname === "/register" && request.method === "POST") {
			let body;
			try {
				body = await request.json();
			} catch (e) {
				return new Response("bad json", { status: 400 });
			}
			const name = String(body.name || "");
			const uuid = String(body.uuid || "").replace(/-/g, "").toLowerCase();
			let format = body.format == null ? "" : String(body.format);
			let armor = body.armor == null ? "" : String(body.armor).toLowerCase();
			if (!/^[A-Za-z0-9_]{1,16}$/.test(name) || !/^[0-9a-f]{32}$/.test(uuid)) {
				return new Response("bad data", { status: 400 });
			}
			if (format.length > MAX_FORMAT) {
				format = "";
			}
			if (!ARMOR_PATTERN.test(armor) || armor === "|||") {
				armor = "";
			}
			await env.USERS.put("u:" + uuid, name, { expirationTtl: TTL_SECONDS, metadata: { name, format, armor } });
			return new Response("ok");
		}

		if (url.pathname === "/users" && request.method === "GET") {
			let answer = cached;
			if (!answer || Date.now() - answer.at >= LIST_CACHE_MS) {
				const at = Date.now();
				answer = cached = { body: await readUsers(env), at };
			}
			return new Response(answer.body, {
				headers: { "content-type": "application/json", "cache-control": "public, max-age=30" }
			});
		}

		return new Response("Parz registry", { status: 200 });
	}
};
