package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The pure block journal: which blocks did <em>this</em> arena change, and in which order must they be
 * put back.
 *
 * <p>Isolation rules encoded here:</p>
 * <ul>
 *   <li>only the <em>first</em> state of a block is remembered - overwriting it with an already
 *       modified state would restore the arena into itself;</li>
 *   <li>a block is one entry, so a second modification of the same block cannot corrupt the journal;</li>
 *   <li>restoration runs <em>backwards</em> through the record order (the last thing the plugin built
 *       is removed first), which keeps stacked changes coherent;</li>
 *   <li>the journal never knows about an arena it was not created for: two arenas in the same world
 *       restore exactly their own blocks because each has its own instance (and its own file).</li>
 * </ul>
 *
 * <p>No Bukkit types: the server layer reads and writes blocks and delegates every bookkeeping
 * decision to this class, so the journal behaviour is testable headlessly.</p>
 */
public final class JournalCore {

    private final Map<Long, JournalEntry> entries = new LinkedHashMap<>();
    private boolean dirty;

    /** Remembers the current state of a block, only the first time it is touched. */
    public boolean record(JournalEntry entry) {
        if (entry == null) {
            return false;
        }
        if (entries.containsKey(entry.key())) {
            return false;
        }
        entries.put(entry.key(), entry);
        dirty = true;
        return true;
    }

    public boolean contains(JournalEntry entry) {
        return entry != null && entries.containsKey(entry.key());
    }

    /** Original state of a block, if it was journaled. */
    public JournalEntry original(long key) {
        return entries.get(key);
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean isDirty() {
        return dirty;
    }

    public void markSaved() {
        dirty = false;
    }

    /**
     * Restore order: every entry, newest recorded first.
     *
     * <p>Reversing matters for stacked edits (a platform built into cleared air, then a shrink cutting
     * it again): the last modification is undone first, so no intermediate state is written back over
     * a final one.</p>
     */
    public List<JournalEntry> restoreOrder() {
        List<JournalEntry> out = new ArrayList<>(entries.values());
        Collections.reverse(out);
        return out;
    }

    /** Record order, for persistence. */
    public List<JournalEntry> entries() {
        return List.copyOf(entries.values());
    }

    /** Removes every entry (after a successful restore). */
    public void clear() {
        if (!entries.isEmpty()) {
            dirty = true;
        }
        entries.clear();
    }

    /** Loads persisted entries without marking the journal dirty. Duplicates are ignored. */
    public void load(List<JournalEntry> loaded) {
        if (loaded == null) {
            return;
        }
        for (JournalEntry entry : loaded) {
            if (entry != null) {
                entries.putIfAbsent(entry.key(), entry);
            }
        }
        dirty = false;
    }

    /** Serialised entries for {@code journals/<arena>.yml}. */
    public List<String> toLines() {
        List<String> out = new ArrayList<>(entries.size());
        for (JournalEntry entry : entries.values()) {
            out.add(entry.toLine());
        }
        return out;
    }

    /**
     * Parses persisted lines, skipping malformed ones.
     *
     * @return the parsed entries (never {@code null}) - malformed lines are counted in
     *         {@link Result#skipped()}
     */
    public static Result parse(List<String> lines) {
        List<JournalEntry> parsed = new ArrayList<>();
        int skipped = 0;
        if (lines != null) {
            for (String line : lines) {
                JournalEntry entry = JournalEntry.parse(line);
                if (entry == null) {
                    skipped++;
                } else {
                    parsed.add(entry);
                }
            }
        }
        return new Result(parsed, skipped);
    }

    /** Parsed journal plus the number of lines that could not be read. */
    public record Result(List<JournalEntry> entries, int skipped) {
    }

    /**
     * Blocks in the given world that this journal claims.
     *
     * <p>Used by the conflict validation between two arenas in the same world: if the same block
     * belongs to two journals, the arenas are physically overlapping and must not both be enabled.</p>
     */
    public Set<Long> keysIn(String world) {
        Set<Long> out = new LinkedHashSet<>();
        for (JournalEntry entry : entries.values()) {
            if (entry.world().equalsIgnoreCase(world)) {
                out.add(entry.key());
            }
        }
        return out;
    }

    /** Number of entries written per world (diagnostics). */
    public Map<String, Integer> countsPerWorld() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (JournalEntry entry : entries.values()) {
            out.merge(entry.world(), 1, Integer::sum);
        }
        return out;
    }
}
