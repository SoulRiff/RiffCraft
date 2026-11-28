package dev.riffcraft.signal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JackPickerTest {
    @Test void pedalInputOnRight() {
        assertEquals(Jack.IN, JackPicker.forPedal(0.8));
        assertEquals(Jack.OUT, JackPicker.forPedal(0.2));
    }

    @Test void amp() {
        assertEquals(Jack.SPEAKER_OUT, JackPicker.forAmp(true));
        assertEquals(Jack.IN, JackPicker.forAmp(false));
    }
}
