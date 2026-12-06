package com.geointelli.ai.property.service.service.impl;

import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.PlaceSearchIndexService;

import lombok.extern.slf4j.Slf4j;

/** {@link PlaceSearchIndexService} running {@link PlaceSearchReader#rebuildIndex()} in its own transaction. */
@Service
@Slf4j
public class PlaceSearchIndexServiceImpl implements PlaceSearchIndexService {

    private final PlaceSearchReader reader;
    private final TransactionTemplate transactions;

    public PlaceSearchIndexServiceImpl(PlaceSearchReader reader, PlatformTransactionManager transactionManager) {
        this.reader = reader;
        this.transactions = new TransactionTemplate(transactionManager);
        // a rebuild started inside another transaction (an import's) must not wait for it, nor be rolled back by it
        this.transactions.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public RefreshResult refresh() {
        long started = System.nanoTime();
        if (!reader.hasTable(PlaceSearchReader.INDEX_TABLE)) {
            return new RefreshResult(false, Map.of(), 0);
        }
        Map<PlaceType, Integer> rows = transactions.execute(status -> reader.rebuildIndex());
        long millis = (System.nanoTime() - started) / 1_000_000;
        log.info("Place search index rebuilt in {} ms: {}", millis, rows);
        return new RefreshResult(true, rows, millis);
    }

    @Override
    public void refreshQuietly(String reason) {
        try {
            if (!refresh().rebuilt()) {
                log.debug("Place search index not rebuilt ({}): migration V64 is not applied", reason);
            }
        } catch (RuntimeException failure) {
            log.warn("Place search index rebuild failed ({}); the previous rows stay: {}", reason,
                    failure.getClass().getSimpleName());
        }
    }
}
