package id.my.chiroot.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import id.my.chiroot.tv.data.PlaylistRemovalGate;

/** E.1 regression tests: prevent duplicate playlist-entry DELETEs. */
public class PlaylistRemovalGateTest {

    @Test
    public void invalidId_neverStartsADeletion() {
        PlaylistRemovalGate gate = new PlaylistRemovalGate();
        assertFalse(gate.tryStart(null));
        assertFalse(gate.tryStart(""));
    }

    @Test
    public void sameEntry_cannotStartTwiceWhileFirstIsInFlight() {
        PlaylistRemovalGate gate = new PlaylistRemovalGate();
        assertTrue(gate.tryStart("playlist-item-a"));
        assertFalse(gate.tryStart("playlist-item-a"));
    }

    @Test
    public void failureOrSuccess_finishAllowsSafeRetry_withoutBlockingOtherEntry() {
        PlaylistRemovalGate gate = new PlaylistRemovalGate();
        assertTrue(gate.tryStart("playlist-item-a"));
        // A distinct entry is not collateral damage.
        assertTrue(gate.tryStart("playlist-item-b"));
        // finish is called for both network success and failure.
        gate.finish("playlist-item-a");
        assertTrue(gate.tryStart("playlist-item-a"));
    }
}
