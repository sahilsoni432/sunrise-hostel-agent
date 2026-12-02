package com.sunrisehostel.mcp;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Guest(
        @JsonProperty("id") String guestId,
        String name,
        int room,
        @JsonProperty("check_in") String checkIn,
        @JsonProperty("checkout") String checkOut,
        String status,
        @JsonProperty("checked_in_at") String checkedInAt,
        @JsonProperty("checked_out_at") String checkedOutAt) {

    public Guest withStatusAndCheckIn(String newStatus, String newCheckedInAt) {
        return new Guest(guestId, name, room, checkIn, checkOut, newStatus, newCheckedInAt, checkedOutAt);
    }

    public Guest withStatusAndCheckOut(String newStatus, String newCheckOut, String newCheckedOutAt) {
        return new Guest(guestId, name, room, checkIn, newCheckOut, newStatus, checkedInAt, newCheckedOutAt);
    }
}
