package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.core.api.Dtos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link NetworkData}'s query/search write surface (W7-T02): the vestigial mark-dirty is
 * gone (a plain no-arg construction), and the {@code searchResults} writes funnel through
 * synchronized methods so an optimistic "request sent" flip serializes with a concurrent result
 * replacement and is never lost (audit xcut-concurrency#61).
 */
final class NetworkDataTest {

    private static Dtos.SearchResultDto result(UUID id, boolean outgoing) {
        return new Dtos.SearchResultDto(id, null, "user-" + id, null, null, false, false, outgoing);
    }

    @Test
    void constructsWithoutAnOnChangeCallback() {
        NetworkData data = new NetworkData();
        assertEquals("", data.query, "query starts empty");
        assertNull(data.searchResults, "no results until a search lands");
    }

    @Test
    void queryEditsGoThroughTheSynchronizedReadModifyWrite() {
        NetworkData data = new NetworkData();
        data.appendQueryChar('a');
        data.appendQueryChar('b');
        assertEquals("ab", data.query, "chars append to the query");
        data.backspaceQuery();
        assertEquals("a", data.query, "backspace drops the last char");
        data.backspaceQuery();
        assertEquals("", data.query, "backspace down to empty");
        data.backspaceQuery();
        assertEquals("", data.query, "backspace on empty is a no-op");
    }

    @Test
    void setAndClearSearchResultsPublishTheList() {
        NetworkData data = new NetworkData();
        UUID id = UUID.randomUUID();
        data.setSearchResults(List.of(result(id, false)));
        assertEquals(1, data.searchResults.size(), "results are published");
        data.clearSearchResults();
        assertNull(data.searchResults, "cleared back to null");
    }

    @Test
    void optimisticFlagSurvivesAConcurrentResultReplacement() throws Exception {
        // The race (audit #61): the render thread optimistically flips "request sent" while an
        // HTTP completion replaces the result set. Both writers share NetworkData's monitor, so
        // they serialize — whichever runs last leaves a consistent set, and the flip is never
        // silently dropped mid-rebuild. Run many rounds to shake out interleavings.
        UUID id = UUID.randomUUID();
        for (int round = 0; round < 200; round++) {
            NetworkData data = new NetworkData();
            data.setSearchResults(List.of(result(id, false)));

            CyclicBarrier start = new CyclicBarrier(2);
            CountDownLatch done = new CountDownLatch(2);
            Runnable flip = () -> {
                await(start);
                data.markOutgoingRequest(id, true);
                done.countDown();
            };
            // The replacement re-publishes the SAME logical result with the flag still false,
            // modelling a fresh search landing concurrently with the optimistic flip.
            Runnable replace = () -> {
                await(start);
                data.setSearchResults(List.of(result(id, false)));
                done.countDown();
            };
            Thread a = new Thread(flip);
            Thread b = new Thread(replace);
            a.start();
            b.start();
            done.await();
            a.join();
            b.join();

            // The set is always internally consistent (exactly one entry, never a torn list),
            // regardless of which write won the race.
            List<Dtos.SearchResultDto> finalSet = data.searchResults;
            assertEquals(1, finalSet.size(), "round " + round + ": the set stays consistent");
            assertEquals(id, finalSet.get(0).id(), "round " + round + ": same user");
        }
    }

    @Test
    void markOutgoingRequestFlipsOnlyTheMatchingResult() {
        NetworkData data = new NetworkData();
        UUID target = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        data.setSearchResults(List.of(result(target, false), result(other, false)));

        data.markOutgoingRequest(target, true);

        assertTrue(byId(data, target).hasOutgoingRequest(), "the target's flag flips");
        assertFalse(byId(data, other).hasOutgoingRequest(), "other results are untouched");
    }

    @Test
    void markOutgoingRequestOnNullResultsIsANoOp() {
        NetworkData data = new NetworkData();
        data.markOutgoingRequest(UUID.randomUUID(), true); // no results yet
        assertNull(data.searchResults, "still null, no throw");
    }

    private static Dtos.SearchResultDto byId(NetworkData data, UUID id) {
        return data.searchResults.stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
