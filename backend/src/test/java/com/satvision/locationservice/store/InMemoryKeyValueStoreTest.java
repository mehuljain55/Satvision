package com.satvision.locationservice.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The in-memory store must behave like the Redis commands the repositories rely on. */
class InMemoryKeyValueStoreTest {

    private final InMemoryKeyValueStore store = new InMemoryKeyValueStore();

    @Test
    void stringsTtlAndSetIfAbsent() throws InterruptedException {
        store.set("a", "1", Duration.ofMillis(50));
        assertThat(store.get("a")).isEqualTo("1");
        assertThat(store.setIfAbsent("a", "2", Duration.ofMinutes(1))).isFalse();
        Thread.sleep(80);
        assertThat(store.get("a")).isNull();
        assertThat(store.setIfAbsent("a", "2", Duration.ofMinutes(1))).isTrue();
        assertThat(store.get("a")).isEqualTo("2");
        assertThat(store.multiGet(List.of("a", "missing"))).containsExactly("2", null);
        assertThat(store.increment("n")).isEqualTo(1);
        assertThat(store.increment("n")).isEqualTo(2);
    }

    @Test
    void renameReplacesTargetAtomically() {
        store.sAdd("g:tmp", List.of("1", "2"));
        store.sAdd("g", List.of("9"));
        store.rename("g:tmp", "g");
        assertThat(store.sMembers("g")).containsExactlyInAnyOrder("1", "2");
        assertThat(store.exists("g:tmp")).isFalse();
        assertThatThrownBy(() -> store.rename("nope", "x")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sortedSetLexPrefixSubstringAndScores() {
        store.zAddAll("idx", Map.of("iss (zarya)|25544", 0d, "iss (nauka)|49044", 0d, "starlink-1007|44713", 0d));
        assertThat(store.zRangeByLexPrefix("idx", "iss")).containsExactly("iss (nauka)|49044", "iss (zarya)|25544");
        assertThat(store.zMembersContaining("idx", "link")).containsExactly("starlink-1007|44713");
        assertThat(store.zMembersContaining("idx", "*")).isEmpty(); // literal, not a glob

        store.zAdd("active", "1", 300);
        store.zAdd("active", "2", 100);
        store.zAdd("active", "3", 200);
        assertThat(store.zRange("active")).containsExactly("2", "3", "1");
        store.zRemRangeByScore("active", 0, 150);
        assertThat(store.zRange("active")).containsExactly("3", "1");
        assertThat(store.zScore("active", "1")).isEqualTo(300d);
    }

    @Test
    void listKeepsLastN() {
        for (int i = 0; i < 10; i++) {
            store.rPush("trail", String.valueOf(i));
            store.lKeepLast("trail", 3);
        }
        assertThat(store.lRange("trail")).containsExactly("7", "8", "9");
    }

    @Test
    void geoRadiusNearestFirst() {
        // Delhi, Jaipur (~240 km), Mumbai (~1150 km)
        store.geoAddAll("geo", Map.of(
                "delhi", new double[] { 77.21, 28.61 },
                "jaipur", new double[] { 75.79, 26.91 },
                "mumbai", new double[] { 72.88, 19.08 }));
        var hits = store.geoRadius("geo", 28.61, 77.21, 500);
        assertThat(hits.keySet()).containsExactly("delhi", "jaipur");
        assertThat(hits.get("jaipur")).isCloseTo(238, within(10.0));
    }

    @Test
    void sweepRemovesExpired() throws InterruptedException {
        store.set("x", "1", Duration.ofMillis(10));
        store.set("y", "1");
        Thread.sleep(30);
        store.sweep();
        assertThat(store.size()).isEqualTo(1);
    }
}
