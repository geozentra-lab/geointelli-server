package com.geointelli.ai.property.service.entity;

/** The evidence that linked a listing to a property (SCRUM-120). */
public enum ListingMatchMethod {
    /** Same street address, and the listing's coordinates fall in the property's parcel (or its building's parcel). */
    ADDRESS_AND_PARCEL,
    /** Same street address; no parcel under the listing's coordinates to confirm or contradict it. */
    ADDRESS
}
