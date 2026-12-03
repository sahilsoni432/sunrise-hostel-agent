package com.sunrisehostel.concierge.session;

public class UnknownGuestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnknownGuestException(String guestId) {
        super("Unknown guest id: " + guestId);
    }
}
