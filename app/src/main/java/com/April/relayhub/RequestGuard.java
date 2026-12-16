package com.April.relayhub;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Per-site configuration/request ownership. No Android, network, storage or wall clock. */
public final class RequestGuard {
    private static final long ERROR_DELAY_MS = 5000L;
    private static final long ERROR_MAX_MS = 120000L;
    private static final long AUTH_DELAY_MS = 60000L;
    private static final long AUTH_MAX_MS = 300000L;

    public static final class Ticket {
        public final String siteId;
        private final String identity;
        private final long generation;

        private Ticket(String siteId, String identity, long generation) {
            this.siteId = siteId;
            this.identity = identity;
            this.generation = generation;
        }
    }

    private static final class State {
        final String identity;
        long generation, retryAt;
        int failures;
        boolean inFlight;
        State(String identity) { this.identity = identity; }
    }

    private final Map<String, State> states = new LinkedHashMap<>();
    // Never reset on deletion/import: removing and re-adding an identical ID/config is a new owner.
    private long generation;

    /** Resolve actions by ID, never by a Site retained by an old card/dialog/menu. */
    public static Site resolve(List<Site> sites, String id) {
        if (id == null) return null;
        for (Site site : sites) if (id.equals(site.id)) return site.copy();
        return null;
    }

    /** Opaque configuration identity. Credentials must never be placed in view tags or logs. */
    public static String identity(Site site) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // Raw baseUrl preserves explicit-vs-guessed protocol semantics; baseUsed is runtime only.
            String[] fields = {site.id, site.name, site.baseUrl, site.apiKey, site.accessToken,
                    site.cookie, site.userId, site.type, Double.toString(site.quotaPerUnit),
                    site.currency, Integer.toString(site.color), Boolean.toString(site.enabled)};
            for (String field : fields) {
                byte[] bytes = (field == null ? "" : field).getBytes(StandardCharsets.UTF_8);
                int n = bytes.length;
                digest.update((byte) (n >>> 24)); digest.update((byte) (n >>> 16));
                digest.update((byte) (n >>> 8)); digest.update((byte) n);
                digest.update(bytes);
            }
            StringBuilder out = new StringBuilder(64);
            for (byte b : digest.digest()) {
                out.append(Character.forDigit((b >>> 4) & 15, 16));
                out.append(Character.forDigit(b & 15, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    /** Returns added/changed/deleted IDs whose snapshots, detail and scheduled work must be dropped. */
    public synchronized Set<String> sync(List<Site> sites) {
        Set<String> seen = new HashSet<>();
        Set<String> invalidated = new HashSet<>();
        for (Site site : sites) {
            seen.add(site.id);
            String identity = identity(site);
            State old = states.get(site.id);
            if (old == null || !old.identity.equals(identity)) {
                states.put(site.id, new State(identity));
                invalidated.add(site.id);
            }
        }
        for (String id : new HashSet<>(states.keySet())) {
            if (!seen.contains(id)) { states.remove(id); invalidated.add(id); }
        }
        return invalidated;
    }

    /** Same-config requests coalesce. Manual bypasses backoff, not the one-in-flight bound. */
    public synchronized Ticket begin(Site site, boolean manual, long now) {
        State state = states.get(site.id);
        String identity = identity(site);
        if (!site.enabled || state == null || !state.identity.equals(identity)
                || state.inFlight || (!manual && now < state.retryAt)) return null;
        state.inFlight = true;
        state.generation = ++generation;
        return new Ticket(site.id, identity, state.generation);
    }

    /** Must be called only after sync(current Store sites). False means absolutely no publication. */
    public synchronized boolean complete(Ticket ticket, boolean ok, boolean authFailure, long now) {
        State state = current(ticket);
        if (state == null || !state.inFlight) return false;
        state.inFlight = false;
        if (ok) {
            state.failures = 0;
            state.retryAt = 0;
        } else {
            state.failures = Math.min(16, state.failures + 1);
            long delay = authFailure ? AUTH_DELAY_MS : ERROR_DELAY_MS;
            long cap = authFailure ? AUTH_MAX_MS : ERROR_MAX_MS;
            for (int i = 1; i < state.failures && delay < cap; i++) delay = Math.min(cap, delay * 2);
            state.retryAt = now > Long.MAX_VALUE - delay ? Long.MAX_VALUE : now + delay;
        }
        return true;
    }

    private State current(Ticket ticket) {
        if (ticket == null) return null;
        State state = states.get(ticket.siteId);
        return state != null && state.generation == ticket.generation
                && state.identity.equals(ticket.identity) ? state : null;
    }

    public synchronized boolean hasInFlight() {
        for (State state : states.values()) if (state.inFlight) return true;
        return false;
    }

    /** Explicit import/lifecycle invalidation, even if imported fields happen to be identical. */
    public synchronized void clear() { states.clear(); }

    public static boolean authenticationFailure(int code, String error) {
        if (code == 401 || code == 403) return true;
        String text = error == null ? "" : error.toLowerCase(Locale.ROOT);
        return text.contains("401") || text.contains("403") || text.contains("unauthorized")
                || text.contains("invalid_api_key") || text.contains("invalid api key")
                || text.contains("authentication") || text.contains("forbidden")
                || text.contains("凭据") || text.contains("鉴权") || text.contains("认证")
                || text.contains("权限不足") || text.contains("key 无效") || text.contains("key无效");
    }
}
