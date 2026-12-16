package com.linlijiewu.app.ui.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ProfileFormTest {
    private static String repeat(char c, int n) {
        return new String(new char[n]).replace('\0', c);
    }

    @Test
    public void trimsAndTurnsBlankContactIntoNull() {
        ProfileForm form = ProfileForm.of("  舒煜 ", "   ");
        assertNull(form.error);
        assertEquals("舒煜", form.nickname);
        assertNull(form.contact);
        assertEquals("微信 abc", ProfileForm.of("舒煜", " 微信 abc ").contact);
    }

    @Test
    public void validatesLengthsLikeServer() {
        assertEquals(ProfileForm.Error.NICKNAME_EMPTY, ProfileForm.of("   ", null).error);
        assertEquals(ProfileForm.Error.NICKNAME_EMPTY, ProfileForm.of(null, "x").error);
        assertNull(ProfileForm.of(repeat('名', 32), repeat('c', 64)).error);
        assertEquals(ProfileForm.Error.NICKNAME_TOO_LONG, ProfileForm.of(repeat('名', 33), null).error);
        assertEquals(ProfileForm.Error.CONTACT_TOO_LONG, ProfileForm.of("舒煜", repeat('c', 65)).error);
    }

    @Test
    public void detectsUnchangedProfile() {
        assertTrue(ProfileForm.of(" 舒煜 ", "").sameAs("舒煜", null));
        assertTrue(ProfileForm.of("舒煜", "微信 abc").sameAs("舒煜", "微信 abc"));
        assertFalse(ProfileForm.of("舒煜", "").sameAs("舒煜", "微信 abc"));
        assertFalse(ProfileForm.of("舒煜2", "微信 abc").sameAs("舒煜", "微信 abc"));
    }
}
