package dev.murmur.storage;

import dev.murmur.codec.Base64Url;
import dev.murmur.crypto.ChannelKeys;
import dev.murmur.crypto.GroupKey;
import dev.murmur.crypto.Identity;
import dev.murmur.crypto.PublicIdentity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The unlocked keystore contents: this player's identity, group keys (one primary for sending, older ones
 * kept for reading only, which is how rotation works) and contacts. Also caches the derived channel keys
 * used to recognise and decrypt messages. Pure Java; not thread-safe (used from the client thread).
 */
public final class Vault implements AutoCloseable {
	public record Group(GroupKey key, String label, boolean primary, long createdAt) {
	}

	public record Contact(PublicIdentity identity, boolean verified, long addedAt) {
		public String name() {
			return identity.name();
		}
	}

	/** What a channel belongs to. {@code contact} is set for pairwise channels; {@code group} for group channels. */
	public record ChannelInfo(ChannelKeys channel, Group group, Contact contact) {
	}

	public enum AddResult { ADDED, ALREADY_PRESENT, NAME_TAKEN, IS_SELF, KEYS_CHANGED }

	private final Identity identity;
	private final List<Group> groups = new ArrayList<>();
	private final List<Contact> contacts = new ArrayList<>();
	private final Map<String, ChannelInfo> channels = new LinkedHashMap<>();
	private boolean closed;

	private Vault(Identity identity) {
		this.identity = identity;
	}

	public static Vault createNew() {
		Vault v = new Vault(Identity.generate());
		v.rebuildChannels();
		return v;
	}

	/** Restores from decrypted data. Invalid entries throw: a keystore that fails here is treated as corrupt. */
	public static Vault fromData(KeystoreData data) {
		if (data.identity == null) {
			throw new IllegalArgumentException("keystore has no identity");
		}
		Identity id = Identity.restore(dec(data.identity.x25519Private), dec(data.identity.ed25519Private),
				dec(data.identity.x25519Public), dec(data.identity.ed25519Public));
		Vault v = new Vault(id);
		boolean primarySeen = false;
		for (KeystoreData.GroupKeyData g : data.groupKeys == null ? List.<KeystoreData.GroupKeyData>of() : data.groupKeys) {
			GroupKey key = GroupKey.parse(g.key).orElseThrow(() -> new IllegalArgumentException("bad group key"));
			boolean primary = g.primary && !primarySeen;
			primarySeen |= primary;
			v.groups.add(new Group(key, g.label == null ? "Group" : g.label, primary, g.createdAt));
		}
		if (!primarySeen && !v.groups.isEmpty()) {
			Group last = v.groups.removeLast();
			v.groups.add(new Group(last.key(), last.label(), true, last.createdAt()));
		}
		for (KeystoreData.ContactData c : data.contacts == null ? List.<KeystoreData.ContactData>of() : data.contacts) {
			PublicIdentity pid = PublicIdentity.parse(c.identity).orElseThrow(() -> new IllegalArgumentException("bad contact"));
			v.contacts.add(new Contact(pid, c.verified, c.addedAt));
		}
		v.rebuildChannels();
		return v;
	}

	public KeystoreData toData() {
		KeystoreData d = new KeystoreData();
		d.identity = new KeystoreData.IdentityData();
		d.identity.x25519Private = Base64Url.encode(identity.xPrivatePkcs8());
		d.identity.ed25519Private = Base64Url.encode(identity.edPrivatePkcs8());
		d.identity.x25519Public = Base64Url.encode(identity.xPublic());
		d.identity.ed25519Public = Base64Url.encode(identity.edPublic());
		for (Group g : groups) {
			KeystoreData.GroupKeyData gd = new KeystoreData.GroupKeyData();
			gd.key = g.key().export();
			gd.label = g.label();
			gd.primary = g.primary();
			gd.createdAt = g.createdAt();
			d.groupKeys.add(gd);
		}
		for (Contact c : contacts) {
			KeystoreData.ContactData cd = new KeystoreData.ContactData();
			cd.identity = c.identity().export();
			cd.verified = c.verified();
			cd.addedAt = c.addedAt();
			d.contacts.add(cd);
		}
		return d;
	}

	public Identity identity() {
		return identity;
	}

	public List<Group> groups() {
		return Collections.unmodifiableList(groups);
	}

	public Optional<Group> primaryGroup() {
		return groups.stream().filter(Group::primary).findFirst();
	}

	public List<Contact> contacts() {
		return Collections.unmodifiableList(contacts);
	}

	public Optional<Contact> contactByName(String name) {
		return contacts.stream().filter(c -> c.name().equalsIgnoreCase(name)).findFirst();
	}

	/** The contact a server-side UUID belongs to (online-mode UUID or the offline-mode UUID of their name). */
	public Optional<Contact> contactForUuid(UUID uuid) {
		return contacts.stream().filter(c -> c.identity().matchesUuid(uuid)).findFirst();
	}

	/** All channels to try on incoming lines: every group key (incl. read-only old ones) and every contact. */
	public List<ChannelKeys> receiveChannels() {
		return channels.values().stream().map(ChannelInfo::channel).toList();
	}

	public Optional<ChannelInfo> channelInfo(ChannelKeys channel) {
		return Optional.ofNullable(channels.get(channel.idHex()));
	}

	public Optional<ChannelKeys> primaryGroupChannel() {
		return primaryGroup().flatMap(g -> channels.values().stream().filter(ci -> ci.group() == g).findFirst())
				.map(ChannelInfo::channel);
	}

	public Optional<ChannelKeys> pairChannel(Contact contact) {
		return channels.values().stream().filter(ci -> ci.contact() == contact).findFirst().map(ChannelInfo::channel);
	}

	// ---- mutations ----

	/** Adds a group key. If {@code makePrimary}, it becomes the sending key and older keys become read-only. */
	public boolean addGroupKey(GroupKey key, boolean makePrimary, long now) {
		for (Group g : groups) {
			if (g.key().sameKeyAs(key)) {
				return false;
			}
		}
		boolean primary = makePrimary || groups.isEmpty();
		if (primary) {
			groups.replaceAll(g -> new Group(g.key(), g.label(), false, g.createdAt()));
		}
		groups.add(new Group(key, "Key " + (groups.size() + 1), primary, now));
		rebuildChannels();
		return true;
	}

	/** Removes all non-primary (read-only) group keys. Returns how many were removed. */
	public int removeOldGroupKeys() {
		List<Group> old = groups.stream().filter(g -> !g.primary()).toList();
		groups.removeAll(old);
		old.forEach(g -> g.key().close());
		rebuildChannels();
		return old.size();
	}

	/** Removes every group key (back to contacts-only messaging). */
	public void removeAllGroupKeys() {
		groups.forEach(g -> g.key().close());
		groups.clear();
		rebuildChannels();
	}

	public AddResult addContact(PublicIdentity id, long now) {
		if (id.sameKeysAs(identity.publicIdentity(id.name(), id.uuid()))) {
			return AddResult.IS_SELF;
		}
		Optional<Contact> sameName = contactByName(id.name());
		if (sameName.isPresent()) {
			if (sameName.get().identity().equals(id)) {
				return AddResult.ALREADY_PRESENT;
			}
			return sameName.get().identity().uuid().equals(id.uuid()) ? AddResult.KEYS_CHANGED : AddResult.NAME_TAKEN;
		}
		if (contacts.stream().anyMatch(c -> c.identity().uuid().equals(id.uuid()))) {
			return AddResult.KEYS_CHANGED;
		}
		contacts.add(new Contact(id, false, now));
		rebuildChannels();
		return AddResult.ADDED;
	}

	/** Replaces a contact whose keys changed (only after the user explicitly confirms). Resets verification. */
	public void replaceContact(PublicIdentity id, long now) {
		contacts.removeIf(c -> c.identity().uuid().equals(id.uuid()) || c.name().equalsIgnoreCase(id.name()));
		contacts.add(new Contact(id, false, now));
		rebuildChannels();
	}

	public boolean removeContact(String name) {
		boolean removed = contacts.removeIf(c -> c.name().equalsIgnoreCase(name));
		if (removed) {
			rebuildChannels();
		}
		return removed;
	}

	public boolean setVerified(String name, boolean verified) {
		for (int i = 0; i < contacts.size(); i++) {
			Contact c = contacts.get(i);
			if (c.name().equalsIgnoreCase(name)) {
				contacts.set(i, new Contact(c.identity(), verified, c.addedAt()));
				rebuildChannels();
				return true;
			}
		}
		return false;
	}

	private void rebuildChannels() {
		channels.values().forEach(ci -> ci.channel().close());
		channels.clear();
		for (Group g : groups) {
			ChannelKeys ch = g.key().channel(g.label());
			channels.put(ch.idHex(), new ChannelInfo(ch, g, null));
		}
		for (Contact c : contacts) {
			try {
				ChannelKeys ch = identity.pairChannel(c.identity());
				channels.put(ch.idHex(), new ChannelInfo(ch, null, c));
			} catch (IllegalArgumentException e) {
				// A contact with an unusable key simply gets no pairwise channel.
			}
		}
	}

	/** Wipes key material (best effort). */
	@Override
	public void close() {
		if (closed) {
			return;
		}
		closed = true;
		channels.values().forEach(ci -> ci.channel().close());
		channels.clear();
		groups.forEach(g -> g.key().close());
	}

	public boolean isClosed() {
		return closed;
	}

	public static String normalizeName(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	private static byte[] dec(String s) {
		return Base64Url.decode(s).orElseThrow(() -> new IllegalArgumentException("bad base64"));
	}
}
