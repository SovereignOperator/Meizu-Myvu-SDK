package dev.myvu.sdk.transport.ble;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GlassesScannerTest {

    @Test
    public void findsGlassesThatDoNotSayTheirName() {
        assertTrue(GlassesScanner.looksLikeMyvu("2C:6F:4E:12:34:56", null, -44, false));
        assertTrue(GlassesScanner.looksLikeMyvu("2c:6f:4e:12:34:56", null, -60, false));
    }

    @Test
    public void addressAloneIsNotEnoughFromFarAway() {
        assertFalse(GlassesScanner.looksLikeMyvu("2C:6F:4E:12:34:56", null, -90, false));
    }

    @Test
    public void nameOrServiceStillWorkAtAnyDistance() {
        assertTrue(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", "MYVU AB12", -90, false));
        assertTrue(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", "Star Air", -90, false));
        assertTrue(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", null, -90, true));
    }

    @Test
    public void leavesOtherDevicesAlone() {
        assertFalse(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", null, -40, false));
        assertFalse(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", "Living room TV", -40, false));
        assertFalse(GlassesScanner.looksLikeMyvu("00:11:22:33:44:55", "Starlight lamp", -40, false));
        assertFalse(GlassesScanner.looksLikeMyvu(null, null, -40, false));
    }
}
