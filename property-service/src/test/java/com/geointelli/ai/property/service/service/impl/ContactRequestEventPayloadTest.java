package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.geointelli.ai.property.service.dto.ContactRequestEventDTO;
import com.geointelli.ai.property.service.dto.PropertyContactRequest;
import com.geointelli.ai.property.service.entity.ContactRequestOutbox;
import com.geointelli.ai.property.service.entity.PropertyContact;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.ContactRequestOutboxRepository;
import com.geointelli.ai.property.service.repository.JdbcProfessionalRankingRepository;
import com.geointelli.ai.property.service.repository.PropertyContactRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.CrmInboundContactService;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

/**
 * The contact-request event names the property's street address and city, read with the existence check together
 * with the property's state, in which the realtor must be licensed.
 */
class ContactRequestEventPayloadTest {
    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private final PropertyContactRepository requests = mock(PropertyContactRepository.class);
    private final ContactRequestOutboxRepository outbox = mock(ContactRequestOutboxRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final CrmInboundContactService crm = mock(CrmInboundContactService.class);
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final ContactRequestServiceImpl contacts = new ContactRequestServiceImpl(requests, outbox, users,
            properties, mock(JdbcProfessionalRankingRepository.class),
            new CrmValidationServiceImpl(FACTORY.getValidator()), crm, json,
            mock(RealtorLicenseVerificationRepository.class));
    private final AtomicReference<ContactRequestOutbox> saved = new AtomicReference<>();

    @AfterAll
    static void close() {
        FACTORY.close();
    }

    @BeforeEach
    void activeRealtor() {
        User requester = user(7L, "requester");
        User realtor = user(8L, "professional");
        when(requests.findByRequesterUserIdAndRequestKey(7L, "key")).thenReturn(Optional.empty());
        when(users.lockForContact(7L)).thenReturn(Optional.of(requester));
        when(users.lockForContact(8L)).thenReturn(Optional.of(realtor));
        when(users.isActiveRealtor(eq(8L), any())).thenReturn(true);
        when(users.isActiveRealtorLicensedIn(eq(8L), eq("FL"), any())).thenReturn(true);
        when(requests.saveAndFlush(any(PropertyContact.class))).thenAnswer(call -> {
            PropertyContact contact = call.getArgument(0);
            contact.setId(55L);
            return contact;
        });
        when(crm.createLead(eq(realtor), any(PropertyContact.class))).thenReturn(66L);
        when(outbox.saveAndFlush(any(ContactRequestOutbox.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return call.getArgument(0);
        });
        when(outbox.findByRequestId(55L)).thenAnswer(call -> Optional.ofNullable(saved.get()));
    }

    private static User user(Long id, String keycloakId) {
        User user = new User();
        user.setId(id);
        user.setKeycloakUserId(keycloakId);
        return user;
    }

    private static PropertyRepository.ContactAddressView address(String street, String city) {
        return address(street, city, "FL");
    }

    private static PropertyRepository.ContactAddressView address(String street, String city, String stateCode) {
        return new PropertyRepository.ContactAddressView() {
            @Override
            public String getAddress() {
                return street;
            }

            @Override
            public String getCity() {
                return city;
            }

            @Override
            public String getStateCode() {
                return stateCode;
            }
        };
    }

    private JsonNode submitAndReadPayload() throws Exception {
        contacts.submit(7L, new PropertyContactRequest(100L, 8L, "Jane Doe", "jane@example.com", null,
                "Arrange a viewing", true, ContactRequestServiceImpl.CONSENT_VERSION), "key");
        return json.readTree(saved.get().getEventJson()).get("payload");
    }

    @Test
    @DisplayName("The payload carries the trimmed street address and city next to the existing fields")
    void addressAndCity() throws Exception {
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address(" 13111 SW 82nd St ", "Miami")));

        JsonNode payload = submitAndReadPayload();

        assertEquals("13111 SW 82nd St", payload.get("propertyAddress").asText());
        assertEquals("Miami", payload.get("propertyCity").asText());
        assertEquals(55L, payload.get("contactRequestId").asLong());
        assertEquals(66L, payload.get("leadId").asLong());
        assertEquals(100L, payload.get("propertyId").asLong());
        assertEquals("Jane Doe", payload.get("contactName").asText());
        assertEquals("jane@example.com", payload.get("contactEmail").asText());
        assertEquals("Arrange a viewing", payload.get("message").asText());
        JsonNode event = json.readTree(saved.get().getEventJson());
        assertEquals(1, event.get("eventVersion").asInt());
        assertEquals("CONTACT_REQUEST", event.get("eventType").asText());
        // the address and the state come with the existence check: no second property query
        verify(properties).findContactAddress(100L);
        verify(properties, never()).existsById(anyLong());
        verify(properties, never()).findStateCode(anyLong());
        verify(users).isActiveRealtorLicensedIn(eq(8L), eq("FL"), any());
    }

    @Test
    @DisplayName("A property without an address sends both fields as null")
    void propertyWithoutAddress() throws Exception {
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address(null, null)));

        JsonNode payload = submitAndReadPayload();

        assertTrue(payload.get("propertyAddress").isNull());
        assertTrue(payload.get("propertyCity").isNull());
        assertEquals("Jane Doe", payload.get("contactName").asText());
    }

    @Test
    @DisplayName("Blank address values are sent as null")
    void blankValues() throws Exception {
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address("400 Ocean Dr", "  ")));

        JsonNode payload = submitAndReadPayload();

        assertEquals("400 Ocean Dr", payload.get("propertyAddress").asText());
        assertTrue(payload.get("propertyCity").isNull());
    }

    @Test
    @DisplayName("The stored event reads back into the contract with the address fields")
    void eventRoundTrip() throws Exception {
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address("13111 SW 82nd St", "Miami")));
        submitAndReadPayload();

        ContactRequestEventDTO event = json.readValue(saved.get().getEventJson(), ContactRequestEventDTO.class);

        assertEquals("13111 SW 82nd St", event.payload().propertyAddress());
        assertEquals("Miami", event.payload().propertyCity());
        assertEquals("property-contact-55", event.eventId());
        assertEquals(100L, event.propertyId());
    }

    @Test
    @DisplayName("A missing property is 404 and nothing is saved")
    void missingProperty() {
        when(properties.findContactAddress(100L)).thenReturn(Optional.empty());

        var error = assertThrows(ResponseStatusException.class, () -> contacts.submit(7L,
                new PropertyContactRequest(100L, 8L, "Jane Doe", "jane@example.com", null, null, true,
                        ContactRequestServiceImpl.CONSENT_VERSION), "key"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        verify(requests, never()).saveAndFlush(any(PropertyContact.class));
        verify(outbox, never()).saveAndFlush(any(ContactRequestOutbox.class));
        assertNull(saved.get());
    }

    @Test
    @DisplayName("A property without a state, or a realtor not licensed in it, is 404 Professional not found")
    void realtorMustBeLicensedInThePropertysState() {
        var request = new PropertyContactRequest(100L, 8L, "Jane Doe", "jane@example.com", null, null, true,
                ContactRequestServiceImpl.CONSENT_VERSION);
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address("1 Main St", "Phoenix", "AZ")));
        var otherState = assertThrows(ResponseStatusException.class, () -> contacts.submit(7L, request, "key"));
        when(properties.findContactAddress(100L)).thenReturn(Optional.of(address("1 Main St", null, null)));
        var noState = assertThrows(ResponseStatusException.class, () -> contacts.submit(7L, request, "key"));

        for (var error : java.util.List.of(otherState, noState)) {
            assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
            assertEquals("Professional not found", error.getReason());
        }
        verify(requests, never()).saveAndFlush(any(PropertyContact.class));
        verify(outbox, never()).saveAndFlush(any(ContactRequestOutbox.class));
        assertNull(saved.get());
    }
}
