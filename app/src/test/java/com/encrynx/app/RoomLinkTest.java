package com.encrynx.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.encrynx.app.security.RoomLink;

import org.junit.Test;

public class RoomLinkTest {

    @Test
    public void roundTripsBothLinkForms() {
        assertEquals("0042", RoomLink.extract(RoomLink.appLink("0042")));
        assertEquals("7310", RoomLink.extract(RoomLink.webLink("7310")));
    }

    @Test
    public void findsTheLinkInsideAWholeSharedMessage() {
        assertEquals("5521", RoomLink.extract(RoomLink.shareText("5521")));
        assertEquals("1234", RoomLink.extract("hey join https://encrynx.netlify.app/room#1234 now"));
    }

    @Test
    public void acceptsABareCode() {
        assertEquals("9876", RoomLink.extract("  9876 "));
    }

    @Test
    public void rejectsOtherText() {
        assertNull(RoomLink.extract("12345"));
        assertNull(RoomLink.extract("encrynx://room/12345"));
        assertNull(RoomLink.extract("encrynx://join/abcdef"));
        assertNull(RoomLink.extract(null));
        assertNull(RoomLink.extract("call me at 1234 tomorrow"));
    }
}
