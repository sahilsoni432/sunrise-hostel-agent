package com.sunrisehostel.concierge.session;

public class UnknownGuestException extends RuntimeException {

    public UnknownGuestException(String guestId) {
        super("Unknown guest id: " + guestId);
    }
}
