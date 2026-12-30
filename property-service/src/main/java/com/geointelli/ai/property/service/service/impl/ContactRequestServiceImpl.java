package com.geointelli.ai.property.service.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.ContactProfessionalDTO;
import com.geointelli.ai.property.service.dto.ContactResponseDTO;
import com.geointelli.ai.property.service.dto.ContactRequestEventDTO;
import com.geointelli.ai.property.service.dto.ContactRequestSubmissionDTO;
import com.geointelli.ai.property.service.dto.CrmPageDTO;
import com.geointelli.ai.property.service.dto.ProfessionalMatch;
import com.geointelli.ai.property.service.dto.PropertyContactRequest;
import com.geointelli.ai.property.service.entity.ContactRequestOutbox;
import com.geointelli.ai.property.service.entity.PropertyContact;
import com.geointelli.ai.property.service.entity.RealtorLicenseVerificationStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.ContactRequestOutboxRepository;
import com.geointelli.ai.property.service.repository.JdbcProfessionalRankingRepository;
import com.geointelli.ai.property.service.repository.JdbcProfessionalRankingRepository.RankedRealtor;
import com.geointelli.ai.property.service.repository.PropertyContactRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.repository.ValidRealtorLicense;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.ContactRequestService;
import com.geointelli.ai.property.service.service.CrmInboundContactService;
import com.geointelli.ai.property.service.service.CrmValidationService;
import lombok.RequiredArgsConstructor;

/** Saves consent, request, recipient-owned CRM lead and immutable event together, without contacting RabbitMQ. */
@Service
@Transactional
@RequiredArgsConstructor
public class ContactRequestServiceImpl implements ContactRequestService {
    public static final String CONSENT_VERSION = "property-contact-v1";
    private final PropertyContactRepository requests;
    private final ContactRequestOutboxRepository outbox;
    private final UserRepository users;
    private final PropertyRepository properties;
    private final JdbcProfessionalRankingRepository ranking;
    private final CrmValidationService validation;
    private final CrmInboundContactService crm;
    private final ObjectMapper json;
    private final RealtorLicenseVerificationRepository licenses;

    @Override
    public ContactRequestSubmissionDTO submit(Long requester, PropertyContactRequest request, String idempotencyKey) {
        PropertyContactRequest value = normalized(request);
        validation.validate(value);
        if (!Boolean.TRUE.equals(value.consent()) || !CONSENT_VERSION.equals(value.consentVersion()))
            throw new IllegalArgumentException("Explicit consent=true and consentVersion=" + CONSENT_VERSION + " are required");
        if (idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,99}"))
            throw new IllegalArgumentException("Idempotency-Key is required: 1-100 letters, digits, dots, underscores, colons or hyphens");
        String hash = hash(value);
        PropertyContact existing = requests.findByRequesterUserIdAndRequestKey(requester, idempotencyKey).orElse(null);
        if (existing != null) return replay(existing, hash);
        // Acquire both user locks in a fixed order, including when the requester is also a professional.
        Long first = Math.min(requester, value.professionalUserId());
        Long second = Math.max(requester, value.professionalUserId());
        User firstUser = users.lockForContact(first).orElseThrow(this::professionalNotFound);
        User secondUser = first.equals(second) ? firstUser : users.lockForContact(second).orElseThrow(this::professionalNotFound);
        User professional = value.professionalUserId().equals(first) ? firstUser : secondUser;
        existing = requests.findByRequesterUserIdAndRequestKey(requester, idempotencyKey).orElse(null);
        if (existing != null) return replay(existing, hash);
        // an active realtor: verified license valid today, realtor role not revoked (SCRUM-204, not the persona)
        if (!users.isActiveRealtor(professional.getId(), LocalDate.now(ZoneOffset.UTC))
                || professional.getKeycloakUserId() == null
                || professional.getKeycloakUserId().isBlank()) throw professionalNotFound();
        // One query checks that the property exists and reads its state and the address the notification names
        PropertyRepository.ContactAddressView address = properties.findContactAddress(value.propertyId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Property not found"));
        // licensed in the property's state (none without a county): otherwise the same answer as an inactive realtor
        String state = address.getStateCode();
        if (state == null || !users.isActiveRealtorLicensedIn(professional.getId(), state, LocalDate.now(ZoneOffset.UTC)))
            throw professionalNotFound();
        Instant submittedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        PropertyContact contact = new PropertyContact();
        contact.setRequesterUserId(requester);
        contact.setProfessionalUserId(professional.getId());
        contact.setPropertyId(value.propertyId());
        contact.setContactName(value.contactName());
        contact.setContactEmail(value.contactEmail());
        contact.setContactPhone(value.contactPhone());
        contact.setMessage(value.message());
        contact.setConsent(true);
        contact.setConsentVersion(CONSENT_VERSION);
        contact.setSubmittedAt(submittedAt);
        contact.setRequestKey(idempotencyKey);
        contact.setRequestHash(hash);
        requests.saveAndFlush(contact);
        contact.setLeadId(crm.createLead(professional, contact));
        requests.saveAndFlush(contact);
        String eventId = "property-contact-" + contact.getId();
        var payload = new ContactRequestEventDTO.ContactPayload(contact.getId(), contact.getLeadId(),
            contact.getPropertyId(), contact.getContactName(), contact.getContactEmail(),
            contact.getContactPhone(), contact.getMessage(), validation.normalize(address.getAddress()),
            validation.normalize(address.getCity()));
        var event = new ContactRequestEventDTO(eventId, "property-service", 1, "CONTACT_REQUEST",
            professional.getKeycloakUserId(), null, null, contact.getPropertyId(),
            "contact-request:" + contact.getId(), submittedAt, payload);
        ContactRequestOutbox delivery = new ContactRequestOutbox();
        delivery.setRequestId(contact.getId());
        delivery.setEventId(eventId);
        try { delivery.setEventJson(json.writeValueAsString(event)); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Could not prepare contact delivery", error); }
        delivery.setNextAttemptAt(submittedAt);
        outbox.saveAndFlush(delivery);
        return new ContactRequestSubmissionDTO(dto(contact), true);
    }

    @Override
    public ContactResponseDTO get(Long actor, Long id) {
        validation.requirePositive(id, "id");
        PropertyContact contact = requests.findById(id).orElseThrow(this::notFound);
        if (!contact.getRequesterUserId().equals(actor) && !contact.getProfessionalUserId().equals(actor)) throw notFound();
        return dto(contact);
    }

    @Override
    public CrmPageDTO<ContactProfessionalDTO> professionals(Long propertyId, int page, int size) {
        Pageable requested = validation.page(page, size);
        Pageable unsorted = PageRequest.of(requested.getPageNumber(), requested.getPageSize());
        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        if (propertyId == null) {
            Page<User> result = users.findActiveRealtors(today, unsorted);
            Map<Long, ValidRealtorLicense> shown =
                shownLicenses(result.getContent().stream().map(User::getId).toList(), null, today);
            return page(result.map(user -> professional(user.getId(), user.getFirstName(), user.getLastName(),
                shown.get(user.getId()), null)), page, size);
        }
        if (propertyId <= 0) throw new IllegalArgumentException("propertyId must be a positive number");
        if (!properties.existsById(propertyId))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Property not found");
        // a property without a county has no known state, so no realtor can be shown as licensed there
        String state = properties.findStateCode(propertyId).orElse(null);
        if (state == null) return page(Page.<ContactProfessionalDTO>empty(unsorted), page, size);
        // service area first (ZIP, COUNTY, STATE), then answered share, closed deals and ID
        Page<RankedRealtor> ranked = ranking.rank(propertyId, state, now, unsorted);
        Map<Long, ValidRealtorLicense> shown =
            shownLicenses(ranked.getContent().stream().map(RankedRealtor::id).toList(), state, today);
        return page(ranked.map(r -> professional(r.id(), r.firstName(), r.lastName(), shown.get(r.id()),
            r.match())), page, size);
    }

    /**
     * One row of the list. Both queries list only realtors with a first and a last name, so no placeholder name is
     * needed; the license fields stay null if the license stopped being valid between the two reads.
     */
    private static ContactProfessionalDTO professional(Long id, String firstName, String lastName,
            ValidRealtorLicense license, ProfessionalMatch match) {
        return new ContactProfessionalDTO(id, firstName.trim() + " " + lastName.trim(),
            license == null ? null : license.brokerageName(),
            license == null ? null : RealtorLicenseVerificationStatus.VERIFIED.name(),
            license == null ? null : license.licensingState(),
            license == null ? null : license.licenseExpirationDate(),
            match);
    }

    private static CrmPageDTO<ContactProfessionalDTO> page(Page<ContactProfessionalDTO> result, int page, int size) {
        return new CrmPageDTO<>(result.getContent(), page, size, result.getTotalElements(), result.getTotalPages());
    }

    /**
     * The license shown for each realtor of the page, read in one query. With a state (the property's),
     * the valid verified license of that state; without, the valid verified license that lasts longest (no
     * expiration date first, then the latest date), the newest submission winning a tie.
     */
    private Map<Long, ValidRealtorLicense> shownLicenses(List<Long> realtorIds, String state, LocalDate today) {
        if (realtorIds.isEmpty()) return Map.of();
        Comparator<ValidRealtorLicense> lastsLongest = Comparator
            .comparing(ValidRealtorLicense::licenseExpirationDate,
                Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
            .thenComparing(ValidRealtorLicense::id);
        return licenses.findValidLicenses(realtorIds, RealtorLicenseVerificationStatus.VERIFIED, today).stream()
            .filter(license -> state == null || state.equals(license.licensingState()))
            .collect(Collectors.toMap(ValidRealtorLicense::userId, Function.identity(),
                (a, b) -> lastsLongest.compare(a, b) >= 0 ? a : b));
    }

    private ContactRequestSubmissionDTO replay(PropertyContact contact, String hash) {
        if (!contact.getRequestHash().equals(hash))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency-Key was already used with different input");
        return new ContactRequestSubmissionDTO(dto(contact), false);
    }

    private ContactResponseDTO dto(PropertyContact contact) {
        var delivery = outbox.findByRequestId(contact.getId()).orElseThrow();
        return new ContactResponseDTO(contact.getId(), contact.getPropertyId(), contact.getProfessionalUserId(),
            contact.getLeadId(), contact.getStatus(), delivery.getStatus(), contact.getSubmittedAt(),
            contact.getContactName(), contact.getContactEmail(), contact.getContactPhone(),
            contact.getMessage(), contact.getConsentVersion());
    }

    private PropertyContactRequest normalized(PropertyContactRequest request) {
        if (request == null) throw new IllegalArgumentException("Request body is required");
        String email = validation.normalize(request.contactEmail());
        return new PropertyContactRequest(request.propertyId(), request.professionalUserId(),
            validation.normalize(request.contactName()), email == null ? null : email.toLowerCase(Locale.ROOT),
            validation.normalize(request.contactPhone()), validation.normalize(request.message()), request.consent(),
            validation.normalize(request.consentVersion()));
    }

    private String hash(PropertyContactRequest value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                ("property-contact-v1:" + json.writeValueAsString(value)).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException | JsonProcessingException error) {
            throw new IllegalStateException("Could not fingerprint contact request", error);
        }
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Contact request not found");
    }
    private ResponseStatusException professionalNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Professional not found");
    }
}

