package nodomain.freeyourgadget.gadgetbridge.externalevents.notifications;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.model.NavigationInfoSpec;

/** Texts recorded from Google Maps 26.49 on Android 17. */
public class GoogleMapsLiveUpdateTest {
    @Test
    public void beforeTurn() {
        final NavigationInfoSpec nav = GoogleMapsNotificationHandler.parseLiveUpdate(
                "600\u00A0m · Slight right toward Nicholas St", "Arrive 9:30 AM", "600\u00A0m", 32, 14753);
        assertEquals("600 m", nav.getDistanceToTurn());
        assertEquals(Integer.valueOf(600), nav.getDistanceToTurnMeters());
        assertEquals("Slight right toward Nicholas St", nav.getInstruction());
        assertEquals("9:30 AM", nav.getETA());
        assertEquals("14.7 km", nav.getDistanceToTarget());
    }

    @Test
    public void atTurn() {
        final NavigationInfoSpec nav = GoogleMapsNotificationHandler.parseLiveUpdate(
                "Turn left onto O'Connor St", "Arrive 9:28 AM", "", 12382, 12925);
        assertNull(nav.getDistanceToTurn());
        assertEquals("Turn left onto O'Connor St", nav.getInstruction());
        assertEquals("540 m", nav.getDistanceToTarget());
    }

    @Test
    public void rerouting() {
        assertNull(GoogleMapsNotificationHandler.parseLiveUpdate("Rerouting...", "Arrive ", "", 0, 14753).getInstruction());
    }
}
