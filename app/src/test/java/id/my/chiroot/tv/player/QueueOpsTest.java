package id.my.chiroot.tv.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import id.my.chiroot.tv.data.Song;

/**
 * Milestone E — queue management operations (spec §13 items 1–9):
 * add, play-next, remove, reorder, clear, current-playback preservation,
 * duplicate entries, empty-queue behavior, entry identity.
 * Media3 timeline parity itself is asserted in CI (PlaybackTick qsize vs
 * cqsize) because JVM tests cannot construct MediaItems.
 */
public class QueueOpsTest {

    private static Song song(String id) throws JSONException {
        JSONObject raw = new JSONObject();
        raw.put("id", id);
        raw.put("title", "T-" + id);
        raw.put("artist", "A-" + id);
        raw.put("audio_path", id + ".mp3");
        raw.put("source_bucket", "chiroot-shared");
        return Song.fromJson(raw);
    }

    private static QueueManager playingThree() throws JSONException {
        QueueManager q = new QueueManager();
        q.setQueue(Arrays.asList(song("a"), song("b"), song("c")), 0);
        return q;
    }

    // 1. Add to queue -----------------------------------------------------

    @Test
    public void add_last_appendsAfterEverything_keepsCurrent() throws JSONException {
        QueueManager q = playingThree();
        String e = q.addLast(song("d"));
        assertEquals(4, q.size());
        assertEquals("a", q.current().id);
        assertEquals("d", q.get(3).id);
        assertEquals(3, q.indexOfEntry(e));
        assertEquals(0, q.index());
    }

    // 2. Play next --------------------------------------------------------

    @Test
    public void playNext_insertsImmediatelyAfterCurrent() throws JSONException {
        QueueManager q = playingThree();
        String e = q.addNext(song("n"));
        assertEquals(4, q.size());
        assertEquals("n", q.get(1).id);
        assertEquals(1, q.indexOfEntry(e));
        // remaining upcoming order preserved
        assertEquals("b", q.get(2).id);
        assertEquals("c", q.get(3).id);
    }

    @Test
    public void playNext_repeated_presses_stackDeterministicLifo()
            throws JSONException {
        // Spec §4: multiple Play Next requests must be deterministic.
        // Existing Chiroot semantics: each insert lands immediately after
        // the current track → first pressed ends up last (LIFO stack).
        QueueManager q = playingThree();
        q.addNext(song("n1"));
        q.addNext(song("n2"));
        assertEquals("n2", q.get(1).id);
        assertEquals("n1", q.get(2).id);
        assertEquals("b", q.get(3).id);
    }

    // 3. Remove upcoming --------------------------------------------------

    @Test
    public void remove_upcoming_preservesOthersAndCurrent() throws JSONException {
        QueueManager q = playingThree();
        String b = q.entryAt(1).entryId;
        assertTrue(q.removeEntry(b) != null);
        assertEquals(2, q.size());
        assertEquals("a", q.current().id);
        assertEquals("c", q.get(1).id);
        assertEquals(-1, q.indexOfEntry(b));
    }

    @Test
    public void remove_beforeCurrent_shiftsIndex_currentStaysSameSong()
            throws JSONException {
        QueueManager q = playingThree();
        q.setIndex(2); // current = c
        q.removeAt(0); // drop a (before current)
        assertEquals(1, q.index());
        assertEquals("c", q.current().id);
    }

    @Test
    public void remove_current_defensive_indexStaysValid_unknownRefused()
            throws JSONException {
        QueueManager q = playingThree();
        String current = q.currentEntryId();
        // Manager-level remove of current is allowed defensively but must
        // keep a valid index; UI ops never target current (QueueActivity
        // renders current only as the header).
        int size = q.size();
        q.removeEntry(current);
        assertEquals(size - 1, q.size());
        assertTrue(q.index() >= 0 || q.isEmpty());
        assertNull(q.removeEntry("missing"));
    }

    // 4. Reorder ----------------------------------------------------------

    @Test
    public void reorder_moveUpAndDown_keepsCurrentAndOthers() throws JSONException {
        QueueManager q = playingThree();
        q.addLast(song("d")); // a | b c d
        String d = q.entryAt(3).entryId;
        String c = q.entryAt(2).entryId;
        assertTrue(q.moveEntry(d, -1)); // a | b d c
        assertEquals("d", q.get(2).id);
        assertEquals("c", q.get(3).id);
        assertTrue(q.moveEntry(c, -1)); // c from 3 → 2 (back to a b c d)
        // current untouched throughout
        assertEquals("a", q.current().id);
        assertEquals(0, q.index());
    }

    @Test
    public void reorder_refusesToTouchCurrentOrLeaveBounds() throws JSONException {
        QueueManager q = playingThree();
        String current = q.currentEntryId();
        assertFalse(q.moveEntry(current, +1));   // never the current track
        assertFalse(q.moveEntry(current, -1));
        String b = q.entryAt(1).entryId;
        assertFalse(q.moveEntry(b, +5));         // out of bounds
        assertFalse(q.moveEntry("missing", +1)); // unknown entry
        assertEquals(3, q.size());
        assertEquals("a", q.current().id);
    }

    @Test
    public void reorder_absoluteMove_restoresOriginalSlot() throws JSONException {
        QueueManager q = playingThree();
        q.addLast(song("d")); // a | b c d
        String d = q.entryAt(3).entryId;
        assertTrue(q.moveEntryTo(d, 1)); // a | d b c
        assertEquals("d", q.get(1).id);
        assertTrue(q.moveEntryTo(d, 3)); // cancel → back to origin
        assertEquals("d", q.get(3).id);
        assertEquals("b", q.get(1).id);
        assertEquals("c", q.get(2).id);
    }

    // 5. Clear upcoming ---------------------------------------------------

    @Test
    public void clearUpcoming_keepsCurrent_dropsTheRest() throws JSONException {
        QueueManager q = playingThree();
        q.addLast(song("d"));
        assertEquals(3, q.clearUpcoming());
        assertEquals(1, q.size());
        assertEquals("a", q.current().id);
        assertEquals(0, q.clearUpcoming()); // idempotent on empty upcoming
    }

    @Test
    public void clearUpcoming_onEmptyQueue_isSafeNoOp() throws JSONException {
        QueueManager q = new QueueManager();
        assertEquals(0, q.clearUpcoming());
        assertTrue(q.isEmpty());
        QueueManager single = new QueueManager();
        single.setSingle(song("x"));
        assertEquals(0, single.clearUpcoming());
        assertEquals("x", single.current().id);
    }

    // 6. Current playback preserved during mutations ----------------------

    @Test
    public void mutations_neverDisturbCurrentIndexOrSong() throws JSONException {
        QueueManager q = playingThree();
        String cur = q.currentEntryId();
        long rev = q.revision();
        q.addLast(song("d"));
        q.addNext(song("n"));
        q.removeEntry(q.entryAt(3).entryId);
        q.moveEntry(q.entryAt(2).entryId, +1);
        assertEquals(cur, q.currentEntryId());
        assertEquals(0, q.index());
        assertEquals("a", q.current().id);
        assertTrue(q.revision() > rev);
    }

    // E.1: consecutive adds while "playing" never move the current slot —
    // the model half of the no-interruption guarantee (the Media3 half —
    // no setMediaItems/prepare on add — is asserted in CI via PlaybackTick
    // status staying PLAYING across queue ops).
    @Test
    public void consecutiveAdds_neverMoveCurrentSlot() throws JSONException {
        QueueManager q = playingThree();
        String cur = q.currentEntryId();
        q.addLast(song("d"));
        q.addLast(song("e"));
        q.addNext(song("n"));
        q.addNext(song("m"));
        assertEquals(7, q.size());
        assertEquals(cur, q.currentEntryId());
        assertEquals(0, q.index());
        assertEquals("a", q.current().id);
    }

    // 7. Duplicate song entries ------------------------------------------

    @Test
    public void duplicates_sameSongTwice_distinctEntryIds_exactLookup()
            throws JSONException {
        QueueManager q = new QueueManager();
        Song dup1 = song("dup");
        Song dup2 = song("dup");
        q.setSingle(dup1);
        String second = q.addLast(dup2);
        assertEquals(2, q.size());
        assertNotEquals(q.entryAt(0).entryId, second);
        // entry lookup is exact even though song id is shared
        assertEquals(1, q.indexOfEntry(second));
        // legacy song-id lookup returns the first occurrence
        assertEquals(0, q.indexOfTrack("dup"));
    }

    @Test
    public void duplicates_removeOne_leavesTheOther() throws JSONException {
        QueueManager q = new QueueManager();
        q.setQueue(Arrays.asList(song("dup"), song("dup"), song("x")), 0);
        String second = q.entryAt(1).entryId;
        q.removeEntry(second);
        assertEquals(2, q.size());
        assertEquals("dup", q.get(0).id);
        assertEquals("x", q.get(1).id);
        assertEquals(-1, q.indexOfEntry(second));
    }

    // 8. After next-track transition -------------------------------------

    @Test
    public void transition_syncsIndexByEntryId_evenWithDuplicates()
            throws JSONException {
        QueueManager q = new QueueManager();
        q.setQueue(Arrays.asList(song("dup"), song("dup")), 0);
        // simulate Media3 transition to the SECOND copy (entry id, not song)
        String second = q.entryAt(1).entryId;
        q.setIndex(q.indexOfEntry(second));
        assertEquals(1, q.index());
        assertEquals(second, q.currentEntryId());
        // and back to the first
        q.setIndex(q.indexOfEntry(q.entryAt(0).entryId));
        assertEquals(0, q.index());
    }

    // 9. Empty queue behavior --------------------------------------------

    @Test
    public void emptyQueue_opsAreSafe() {
        QueueManager q = new QueueManager();
        assertTrue(q.isEmpty());
        assertEquals(-1, q.index());
        assertNull(q.current());
        assertNull(q.currentEntryId());
        assertEquals(-1, q.indexOfEntry("any"));
        assertEquals(0, q.clearUpcoming());
        assertNull(q.removeAt(0));
        assertFalse(q.moveEntry("any", 1));
        assertTrue(q.entryIds().isEmpty());
        assertTrue(q.entries().isEmpty());
        assertTrue(q.snapshot().isEmpty());
    }

    // 12. Milestone F payload prep ---------------------------------------

    @Test
    public void entryIds_orderedAndStable_acrossMutations() throws JSONException {
        QueueManager q = playingThree();
        List<String> before = q.entryIds();
        assertEquals(3, before.size());
        q.addLast(song("d"));
        List<String> after = q.entryIds();
        assertEquals(4, after.size());
        // existing ids unchanged, new id appended — stable identity
        assertEquals(before, after.subList(0, 3));
        // revision counts every mutation
        long rev = q.revision();
        q.clearUpcoming();
        assertTrue(q.revision() > rev);
    }
}
