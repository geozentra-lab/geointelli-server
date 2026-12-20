package com.geointelli.ai.property.service.dto;

import java.util.List;

/**
 * Each row commits independently. A rejected row has a safe code and a message written for the caller: the broken
 * fields and rules, the refused transition, or a fixed retry hint; never database details. Both are null otherwise.
 */
public record LenderApplicationImportResult(int created, int updated, int unchanged, int rejected, List<RowResult> rows) {
    public record RowResult(int row, String status, Long applicationId, String errorCode, String message) {}
}

