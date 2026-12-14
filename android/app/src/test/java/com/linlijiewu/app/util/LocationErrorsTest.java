package com.linlijiewu.app.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import com.linlijiewu.app.R;
import org.junit.Test;

public class LocationErrorsTest {
    @Test
    public void commonAmapCodesMapToActionableKinds() {
        assertEquals(LocationErrors.Kind.SERVICE_OFF, LocationErrors.classify(12));
        for (int code : new int[]{4, 13, 18, 19}) {
            assertEquals("code " + code, LocationErrors.Kind.NETWORK, LocationErrors.classify(code));
        }
        assertEquals(LocationErrors.Kind.WEAK_SIGNAL, LocationErrors.classify(14));
        assertEquals(LocationErrors.Kind.MOCKED, LocationErrors.classify(15));
        assertEquals(LocationErrors.Kind.KEY_INVALID, LocationErrors.classify(7));
    }

    @Test
    public void unknownCodesFallBackToGenericHint() {
        for (int code : new int[]{-1, 0, 1, 6, 33, 999}) {
            assertEquals("code " + code, LocationErrors.Kind.UNKNOWN, LocationErrors.classify(code));
        }
        assertEquals(R.string.location_error_unknown, LocationErrors.message(LocationErrors.Kind.UNKNOWN));
    }

    @Test
    public void everyKindHasItsOwnMessage() {
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (LocationErrors.Kind kind : LocationErrors.Kind.values()) {
            int message = LocationErrors.message(kind);
            assertNotEquals(0, message);
            assertEquals("duplicate message for " + kind, true, seen.add(message));
        }
    }
}
