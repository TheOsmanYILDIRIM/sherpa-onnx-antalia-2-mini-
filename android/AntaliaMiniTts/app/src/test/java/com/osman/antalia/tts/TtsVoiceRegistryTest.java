package com.osman.antalia.tts;

import static org.junit.Assert.*;
import org.junit.Test;

public class TtsVoiceRegistryTest {
    @Test public void exposesAntaliaTenClarviaAndSixPocketVoices() {
        String[] names = TtsVoiceRegistry.androidVoiceNames();
        assertEquals(17, names.length);
        assertEquals("antalia-mini-tr-TR", names[0]);
        assertEquals("clarvia-male_1-tr-TR", names[1]);
        assertEquals("clarvia-male_5-tr-TR", names[10]);
        assertEquals("pocket-male_1-tr-TR",names[11]);
        assertEquals("pocket-female_3-tr-TR",names[16]);
        assertEquals(names.length,TtsVoiceRegistry.displayNames().length);
        assertTrue(TtsVoiceRegistry.isPocket(names[11]));
        assertFalse(TtsVoiceRegistry.isClarvia(names[11]));
        assertEquals("female_3",TtsVoiceRegistry.pocketId(names[16]));
        assertEquals(names[16],TtsVoiceRegistry.resolve(null,names[16]));
    }

    @Test public void mapsClarviaVoiceToModelIndex() {
        assertEquals(0, TtsVoiceRegistry.clarviaIndex("clarvia-male_1-tr-TR"));
        assertEquals(2, TtsVoiceRegistry.clarviaIndex("clarvia-female_1-tr-TR"));
        assertEquals(9, TtsVoiceRegistry.clarviaIndex("clarvia-male_5-tr-TR"));
    }

    @Test public void convertsPitchScaleToSemitones() {
        assertEquals(0f, TtsVoiceRegistry.pitchScaleToSemitones(1f), .001f);
        assertEquals(12f, TtsVoiceRegistry.pitchScaleToSemitones(2f), .001f);
        assertEquals(-12f, TtsVoiceRegistry.pitchScaleToSemitones(.5f), .001f);
    }

    @Test public void configuredVoiceIsFallbackForClientsWithoutVoiceLists() {
        assertEquals("clarvia-female_4-tr-TR",
            TtsVoiceRegistry.resolve(null, "clarvia-female_4-tr-TR"));
        assertEquals(TtsVoiceRegistry.ANTALIA,
            TtsVoiceRegistry.resolve("unknown", "unknown"));
    }
}
