package com.xiaomo.callaid;

import org.junit.Test;
import static org.junit.Assert.*;

public final class PhraseTest {
    @Test public void contactName() {
        assertEquals("奶奶来电话了", Phrase.forCaller("奶奶", true));
        assertEquals("儿子来电话了", Phrase.forCaller(" 儿子\n", true));
    }
    @Test public void unknownCall() {
        assertEquals("有电话打进来了", Phrase.forCaller(null, false));
        assertEquals("陌生号码来电话了", Phrase.forCaller("", true));
    }
    @Test public void nameValidation() {
        assertEquals("", Phrase.sanitize(null));
        assertEquals(30, Phrase.sanitize("x".repeat(500)).length());
    }
}
