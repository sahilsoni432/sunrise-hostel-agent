package com.sunrisehostel.mcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

public class BookingStore {

    private static final DateTimeFormatter SUCCESS_TIME_FORMAT =
            DateTimeFormatter.ofPattern("d MMM yyyy 'at' h:mm a", Locale.ENGLISH);

    private final Map<String, Guest> guests;
    private final Clock clock;

    public BookingStore(Path dataFile, Clock clock) throws IOException {
        this(dataFile, clock, null);
    }

    public BookingStore(Path dataFile, Clock clock, LocalDate referenceDate) throws IOException {
        this.clock = clock;
        ObjectMapper mapper = new ObjectMapper();
        List<Guest> guestRecords = mapper.readValue(dataFile.toFile(), new TypeReference<>() {
        });
        this.guests = new HashMap<>();
        long daysToShift = referenceDate == null
                ? 0
                : ChronoUnit.DAYS.between(referenceDate, LocalDate.now(clock));
        for (Guest guest : guestRecords) {
            validateGuest(guest);
            Guest storedGuest = referenceDate == null ? guest : shiftDates(guest, daysToShift);
            if (guests.putIfAbsent(storedGuest.guestId(), storedGuest) != null) {
                throw new IllegalArgumentException("Duplicate guest id in data file: " + guest.guestId());
            }
        }
    }

    public synchronized Optional<Guest> findById(String guestId) {
        return Optional.ofNullable(guests.get(guestId));
    }

    public synchronized UpdateResult requestCheckIn(
            String guestId, LocalDateTime requestedTime, String requestedTimeValue) {
        Guest guest = guests.get(guestId);
        if (guest == null) {
            return UpdateResult.failure("Booking not found.");
        }
        if (guest.status() != BookingStatus.BOOKED) {
            String message = guest.status() == BookingStatus.CHECKED_IN
                    ? "You're already checked in."
                    : "This booking has already been checked out, so check-in isn't possible.";
            return UpdateResult.failure(message);
        }

        String validationMessage = validateRequestedTime(guest, requestedTime);
        if (validationMessage != null) {
            return UpdateResult.failure(validationMessage);
        }

        Guest updatedGuest = guest.withStatusAndCheckIn(BookingStatus.CHECKED_IN, requestedTimeValue);
        guests.put(guestId, updatedGuest);
        return UpdateResult.success(updatedGuest,
                "Checked in. Check-in time: " + requestedTime.format(SUCCESS_TIME_FORMAT)
                        + ". Booking status is now checked-in.");
    }

    public synchronized UpdateResult requestCheckOut(
            String guestId, LocalDateTime requestedTime, String requestedTimeValue) {
        Guest guest = guests.get(guestId);
        if (guest == null) {
            return UpdateResult.failure("Booking not found.");
        }
        if (guest.status() != BookingStatus.CHECKED_IN) {
            String message = guest.status() == BookingStatus.BOOKED
                    ? "You haven't checked in yet, so checkout isn't possible."
                    : "You've already checked out.";
            return UpdateResult.failure(message);
        }

        String validationMessage = validateRequestedTime(guest, requestedTime);
        if (validationMessage != null) {
            return UpdateResult.failure(validationMessage);
        }

        Guest updatedGuest = guest.withStatusAndCheckOut(
                BookingStatus.CHECKED_OUT, requestedTime.toLocalDate().toString(), requestedTimeValue);
        guests.put(guestId, updatedGuest);
        return UpdateResult.success(updatedGuest,
                "Checked out. New checkout time: " + requestedTime.format(SUCCESS_TIME_FORMAT)
                        + ". Booking status is now checked-out.");
    }

    private String validateRequestedTime(Guest guest, LocalDateTime requestedTime) {
        if (requestedTime.isBefore(LocalDateTime.now(clock))) {
            return "The requested time can't be in the past.";
        }

        LocalDate requestedDate = requestedTime.toLocalDate();
        LocalDate checkInDate = LocalDate.parse(guest.checkIn());
        LocalDate checkOutDate = LocalDate.parse(guest.checkOut());
        if (requestedDate.isBefore(checkInDate) || requestedDate.isAfter(checkOutDate)) {
            return "The requested time must fall between your check-in and checkout dates, inclusive.";
        }
        return null;
    }

    private static Guest shiftDates(Guest guest, long days) {
        return new Guest(
                guest.guestId(),
                guest.name(),
                guest.room(),
                LocalDate.parse(guest.checkIn()).plusDays(days).toString(),
                LocalDate.parse(guest.checkOut()).plusDays(days).toString(),
                guest.status(),
                shiftDateTime(guest.checkedInAt(), days),
                shiftDateTime(guest.checkedOutAt(), days));
    }

    private static String shiftDateTime(String value, long days) {
        return value == null ? null : LocalDateTime.parse(value).plusDays(days).toString();
    }

    private static void validateGuest(Guest guest) {
        if (guest.guestId() == null || guest.guestId().isBlank()
                || guest.name() == null || guest.checkIn() == null || guest.checkOut() == null
                || guest.status() == null) {
            throw new IllegalArgumentException("Guest data contains a missing required field.");
        }
        LocalDate checkInDate;
        LocalDate checkOutDate;
        try {
            checkInDate = LocalDate.parse(guest.checkIn());
            checkOutDate = LocalDate.parse(guest.checkOut());
            if (guest.checkedInAt() != null) {
                LocalDateTime.parse(guest.checkedInAt());
            }
            if (guest.checkedOutAt() != null) {
                LocalDateTime.parse(guest.checkedOutAt());
            }
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Guest data has an invalid date: " + guest.guestId(), exception);
        }
        if (checkOutDate.isBefore(checkInDate)) {
            throw new IllegalArgumentException("Guest data has checkout before check-in: " + guest.guestId());
        }
    }

    public record UpdateResult(boolean success, Guest guest, String message) {

        private static UpdateResult success(Guest guest, String message) {
            return new UpdateResult(true, guest, message);
        }

        private static UpdateResult failure(String message) {
            return new UpdateResult(false, null, message);
        }
    }
}
