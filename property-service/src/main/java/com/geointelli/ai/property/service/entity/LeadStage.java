package com.geointelli.ai.property.service.entity;

import java.util.Arrays;

/** Supported lead progression. CONVERTED and LOST are terminal stages. */
public enum LeadStage {
    NEW, CONTACTED, QUALIFIED, CONVERTED, LOST;

    /** Allows no-op updates, forward progression and closing an open lead as lost. */
    public boolean canChangeTo(LeadStage next) {
        if (next == null) return false;
        if (this == next) return true;
        return switch (this) {
            case NEW -> next == CONTACTED || next == LOST;
            case CONTACTED -> next == QUALIFIED || next == LOST;
            case QUALIFIED -> next == CONVERTED || next == LOST;
            case CONVERTED, LOST -> false;
        };
    }

    /** True while the lead can still move to another stage: every stage but CONVERTED and LOST. */
    public boolean isOpen() {
        return Arrays.stream(values()).anyMatch(next -> next != this && canChangeTo(next));
    }
}
