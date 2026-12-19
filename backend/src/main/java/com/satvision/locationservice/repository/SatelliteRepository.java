package com.satvision.locationservice.repository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Repository;

import com.satvision.locationservice.domain.Satellite;
import com.satvision.locationservice.dto.Responses.GroupSummary;
import com.satvision.locationservice.store.KeyValueStore;

import tools.jackson.databind.json.JsonMapper;

/** Satellite entities, group membership and the name search index (Redis or in-memory store). */
@Repository
public class SatelliteRepository {

    private final KeyValueStore store;
    private final JsonMapper json;

    public SatelliteRepository(KeyValueStore store, JsonMapper json) {
        this.store = store;
        this.json = json;
    }

    // ---- entities -------------------------------------------------------------------------------------------

    public void saveAll(Collection<Satellite> sats, Duration ttl) {
        Map<String, String> values = new HashMap<>(sats.size() * 2);
        for (Satellite s : sats) {
            values.put(RedisKeys.sat(s.noradId()), json.writeValueAsString(s));
        }
        store.setAll(values, ttl);
    }

    public Optional<Satellite> findById(int id) {
        return Optional.ofNullable(store.get(RedisKeys.sat(id))).map(this::read);
    }

    /** Entities for the given ids, in the same order; ids with no entity are skipped. */
    public List<Satellite> findAllById(Collection<Integer> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<String> keys = ids.stream().map(RedisKeys::sat).toList();
        return store.multiGet(keys).stream().filter(Objects::nonNull).map(this::read).toList();
    }

    // ---- groups ---------------------------------------------------------------------------------------------

    public Set<Integer> groupIds(String group) {
        return store.sMembers(RedisKeys.group(group)).stream().map(Integer::valueOf).collect(Collectors.toSet());
    }

    public boolean groupExists(String group) {
        return store.exists(RedisKeys.group(group));
    }

    /** Atomically replace a group's membership: write to a temp key, then RENAME. */
    public void replaceGroup(String group, Collection<Integer> ids) {
        String tmp = RedisKeys.tmp(RedisKeys.group(group));
        store.delete(tmp);
        if (ids.isEmpty()) {
            store.delete(RedisKeys.group(group));
            return;
        }
        store.sAdd(tmp, ids.stream().map(String::valueOf).toList());
        store.rename(tmp, RedisKeys.group(group));
    }

    public void saveGroupSummary(GroupSummary summary) {
        store.hPut(RedisKeys.GROUPS, summary.id(), json.writeValueAsString(summary));
    }

    public Map<String, GroupSummary> groupSummaries() {
        return store.hGetAll(RedisKeys.GROUPS).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> json.readValue(e.getValue(), GroupSummary.class)));
    }

    // ---- name index -----------------------------------------------------------------------------------------

    /** Rebuild the search index from scratch and swap it in atomically. */
    public void rebuildNameIndex(Collection<Satellite> sats) {
        String tmp = RedisKeys.tmp(RedisKeys.NAME_INDEX);
        store.delete(tmp);
        if (sats.isEmpty()) {
            return;
        }
        Map<String, Double> members = new HashMap<>(sats.size() * 2);
        sats.forEach(s -> members.put(indexMember(s), 0d));
        store.zAddAll(tmp, members);
        store.rename(tmp, RedisKeys.NAME_INDEX);
    }

    /** Search ids by name: prefix matches first (lexicographic), then substring matches. */
    public List<Integer> searchIds(String query) {
        String q = query.toLowerCase().strip();
        LinkedHashSet<Integer> ids = new LinkedHashSet<>();
        store.zRangeByLexPrefix(RedisKeys.NAME_INDEX, q).forEach(m -> ids.add(idOf(m)));
        store.zMembersContaining(RedisKeys.NAME_INDEX, q).forEach(m -> ids.add(idOf(m)));
        return new ArrayList<>(ids);
    }

    public long catalogVersion() {
        String v = store.get(RedisKeys.CATALOG_VERSION);
        return v == null ? 0 : Long.parseLong(v);
    }

    public void bumpCatalogVersion() {
        store.increment(RedisKeys.CATALOG_VERSION);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static String indexMember(Satellite s) {
        return s.name().toLowerCase() + "|" + s.noradId();
    }

    private static int idOf(String member) {
        return Integer.parseInt(member.substring(member.lastIndexOf('|') + 1));
    }

    private Satellite read(String v) {
        return json.readValue(v, Satellite.class);
    }
}
