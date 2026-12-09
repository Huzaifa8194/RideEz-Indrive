package com.rideez.app;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class RideMatcherTest {

    private static RideMatcher.Rules rules(String kws, String excl, int mode, int minFare) {
        RideMatcher.Rules r = new RideMatcher.Rules();
        r.keywords = Prefs.splitNorm(kws);
        r.exclude = Prefs.splitNorm(excl);
        r.mode = mode;
        r.minFare = minFare;
        return r;
    }

    // Text exactly as the real InDrive driver list exposes it (from the user's screenshot).
    private static final List<String> LIST_CARD = Arrays.asList(
            "~477 m", "PKR2,452", "Fair price",
            "Galleria Islamabad (I-8 Markaz I 8 Markaz I-8, Islamabad)",
            "PAF Airbase Nur Khan (Chaklala Cantt., Rawalpindi)",
            "Ride A/C", "Pay karke chijen lein hai");

    // The "Ride request" sheet.
    private static final List<String> SHEET = Arrays.asList(
            "sinet.startup.inDriver:id/close", "Ride request", "17.4 km", "Ehtasham ul Hassan", "4.48", "(34)", "1 min.",
            "PKR615", "A", "Murree Road (Faizabad, Rawalpindi)", "B",
            "Bari Imam Sarkar's Holy Shrine (Nurpur Shahan, Islamabad)", "Mini",
            "Accept for PKR615", "Offer your fare", "PKR677", "PKR726", "PKR775", "Close");

    private static final List<String> WAH_CARD = Arrays.asList(
            "~1.2 km", "PKR650", "Fair price", "F-10 Markaz (Sector F-10, Islamabad)", "Lalarukh (Wah Cantt, Rawalpindi)", "Mini");

    private static final int BOTH = RideMatcher.MODE_BOTH, DROP = RideMatcher.MODE_DROPOFF, PICK = RideMatcher.MODE_PICKUP;

    @Test public void parsesRealListCard() {
        RideMatcher.Parsed p = RideMatcher.parse(LIST_CARD);
        assertEquals(2452, p.fare);
        assertEquals("Galleria Islamabad (I-8 Markaz I 8 Markaz I-8, Islamabad)", p.pickup);
        assertEquals("PAF Airbase Nur Khan (Chaklala Cantt., Rawalpindi)", p.dropoff);
        assertEquals("~477 m", p.meta);
    }

    @Test public void parsesRealSheet() {
        RideMatcher.Parsed p = RideMatcher.parse(SHEET);
        assertEquals(615, p.fare);
        assertEquals("Murree Road (Faizabad, Rawalpindi)", p.pickup);
        assertEquals("Bari Imam Sarkar's Holy Shrine (Nurpur Shahan, Islamabad)", p.dropoff);
    }

    @Test public void pickupDropoffBothModes() {
        // Faizabad is the pickup on the sheet
        assertTrue(RideMatcher.evaluate(SHEET, rules("Faizabad", "", PICK, 0)).isMatch());
        assertTrue(RideMatcher.evaluate(SHEET, rules("Faizabad", "", BOTH, 0)).isMatch());
        RideMatcher.Result drop = RideMatcher.evaluate(SHEET, rules("Faizabad", "", DROP, 0));
        assertFalse(drop.isMatch());
        assertEquals("Faizabad is the pickup", drop.reason);

        // Wah Cantt is the drop-off
        RideMatcher.Result r = RideMatcher.evaluate(WAH_CARD, rules("Wah Cantt", "", DROP, 0));
        assertTrue(r.isMatch());
        assertEquals(RideMatcher.WHERE_DROPOFF, r.where);
        assertFalse(RideMatcher.evaluate(WAH_CARD, rules("Wah Cantt", "", PICK, 0)).isMatch());
    }

    @Test public void commentsAndTagsAreNotAddresses() {
        // "lein" only appears in the passenger comment; must not count as pickup/drop-off
        assertFalse(RideMatcher.evaluate(LIST_CARD, rules("lein", "", BOTH, 0)).isMatch());
    }

    @Test public void sectorNamesMatchWithOrWithoutHyphen() {
        assertTrue(RideMatcher.evaluate(WAH_CARD, rules("F10", "", PICK, 0)).isMatch());
        assertTrue(RideMatcher.evaluate(WAH_CARD, rules("f-10", "", PICK, 0)).isMatch());
        assertTrue(RideMatcher.evaluate(LIST_CARD, rules("I8", "", PICK, 0)).isMatch());
    }

    @Test public void cantDoesNotMatchChaklalaCantt() {
        assertFalse(RideMatcher.evaluate(LIST_CARD, rules("Wah Cantt\nWah", "", BOTH, 0)).isMatch());
    }

    @Test public void wholeWordOnly() {
        List<String> card = Arrays.asList("PKR 400", "Saddar (Rawalpindi)", "Wahdat Colony (Rawalpindi)");
        assertFalse(RideMatcher.evaluate(card, rules("wah", "", BOTH, 0)).isMatch());
    }

    @Test public void excludeWins() {
        RideMatcher.Result r = RideMatcher.evaluate(WAH_CARD, rules("wah", "f10", BOTH, 0));
        assertEquals(RideMatcher.Verdict.EXCLUDED, r.verdict);
    }

    @Test public void minFare() {
        assertEquals(RideMatcher.Verdict.FARE_TOO_LOW, RideMatcher.evaluate(WAH_CARD, rules("wah", "", BOTH, 700)).verdict);
        assertTrue(RideMatcher.evaluate(WAH_CARD, rules("wah", "", BOTH, 600)).isMatch());
    }

    @Test public void identityIgnoresTickingText() {
        List<String> a = Arrays.asList("Ehtasham", "Just now", "~480 m", "PKR615", "Murree Road (Faizabad, Rawalpindi)", "Bari Imam (Islamabad)");
        List<String> b = Arrays.asList("Ehtasham", "33 sec. ago", "~455 m", "PKR615", "Murree Road (Faizabad, Rawalpindi)", "Bari Imam (Islamabad)");
        assertEquals(RideMatcher.identity(a), RideMatcher.identity(b));
    }

    @Test public void fareFormats() {
        assertEquals(1200, RideMatcher.fareIn("Rs. 1,200"));
        assertEquals(650, RideMatcher.fareIn("650 PKR"));
        assertEquals(2452, RideMatcher.fareIn("PKR2,452"));
        assertEquals(-1, RideMatcher.fareIn("1.2 km"));
    }

    @Test public void unparsedLayoutFallsBackToWholeCardInBoth() {
        List<String> card = Arrays.asList("PKR 500", "To", "Wah", "Cantt");
        assertTrue(RideMatcher.evaluate(card, rules("wah cantt", "", BOTH, 0)).isMatch());
    }

    @Test public void urduKeyword() {
        List<String> card = Arrays.asList("PKR 500", "صدر (راولپنڈی)", "واہ کینٹ (راولپنڈی)");
        assertTrue(RideMatcher.evaluate(card, rules("واہ کینٹ", "", DROP, 0)).isMatch());
    }

    @Test public void shortPlace() {
        assertEquals("Galleria Islamabad", RideMatcher.shortPlace("Galleria Islamabad (I-8 Markaz, Islamabad)"));
        assertEquals("Saddar", RideMatcher.shortPlace("Saddar"));
    }
}
