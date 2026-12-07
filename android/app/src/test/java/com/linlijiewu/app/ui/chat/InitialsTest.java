package com.linlijiewu.app.ui.chat;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class InitialsTest {
    @Test
    public void skipsTestPrefixAndPunctuation() {
        assertEquals("骐", Initials.of("【测试】骐泽"));
        assertEquals("舒", Initials.of("  (test)舒煜"));
        assertEquals("A", Initials.of("~Alice"));
    }

    @Test
    public void plainNamesAndFallbacks() {
        assertEquals("召", Initials.of("召然"));
        assertEquals("测", Initials.of("【测试】"));
        assertEquals("…", Initials.of("…"));
        assertEquals("", Initials.of(null));
        assertEquals("", Initials.of("  "));
        assertEquals("😀", Initials.of("😀"));
    }
}
