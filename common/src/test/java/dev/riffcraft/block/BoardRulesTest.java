package dev.riffcraft.block;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.block.BoardRules.Click.*;
import static org.junit.jupiter.api.Assertions.*;

class BoardRulesTest {
    @Test void plainClickOnPedalToggles() { assertEquals(TOGGLE, BoardRules.click(false, true)); }
    @Test void sneakClickOnPedalOpensKnobs() { assertEquals(KNOBS, BoardRules.click(true, true)); }
    @Test void sneakClickOnEmptyOpensBoard() { assertEquals(BOARD_MENU, BoardRules.click(true, false)); }
    @Test void plainClickOnEmptyOpensBoard() { assertEquals(BOARD_MENU, BoardRules.click(false, false)); }
}
