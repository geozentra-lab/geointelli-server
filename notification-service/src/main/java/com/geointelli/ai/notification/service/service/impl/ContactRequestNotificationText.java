package com.geointelli.ai.notification.service.service.impl;

import com.geointelli.ai.notification.service.dto.ContactRequestPayloadDTO;

/**
 * Message of a contact-request notification, shown in the inbox and copied into the email. An event without a street
 * address keeps the wording that names the property ID, so events sent by an older producer read as before.
 */
final class ContactRequestNotificationText {
    /** Longer street addresses or cities are not named; the message then falls back as if the value were missing. */
    private static final int MAX_PLACE_LENGTH = 255;
    private static final String OPEN = " Open GeoZentra to view the request and contact details.";

    private ContactRequestNotificationText() {
    }

    /** For example "Jane Doe asked about 13111 SW 82nd St, Miami. Open GeoZentra to view ...". */
    static String message(Long propertyId, ContactRequestPayloadDTO payload) {
        String address = line(payload.propertyAddress());
        if (address == null)
            return "A user requested contact about property " + propertyId + "." + OPEN;
        String city = line(payload.propertyCity());
        String name = line(payload.contactName());
        String place = city == null ? address : address + ", " + city;
        return (name == null ? "A user" : name) + " asked about " + place + (place.endsWith(".") ? "" : ".") + OPEN;
    }

    /** The value on one line, or null when it is blank or too long to show. */
    private static String line(String value) {
        if (value == null)
            return null;
        String line = value.strip().replaceAll("\\s+", " ");
        return line.isEmpty() || line.length() > MAX_PLACE_LENGTH ? null : line;
    }
}
