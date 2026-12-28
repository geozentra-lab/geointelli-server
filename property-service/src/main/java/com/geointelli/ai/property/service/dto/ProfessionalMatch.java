package com.geointelli.ai.property.service.dto;

/**
 * SCRUM-252: how close a realtor of the professionals list works to the property, best first. Read from the realtor's
 * service ZIP codes (SCRUM-251).
 */
public enum ProfessionalMatch {
    /** One of the realtor's service ZIPs is the property's ZIP. */
    ZIP,
    /** Not the property's ZIP, but a service ZIP that reaches into the property's county. */
    COUNTY,
    /** Licensed in the property's state, with no service ZIP in its county (or none at all). */
    STATE
}
