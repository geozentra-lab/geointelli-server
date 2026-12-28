package com.geointelli.ai.property.service.service.impl;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.config.IngestionProperties;
import com.geointelli.ai.property.service.dto.ImportJobDTO;
import com.geointelli.ai.property.service.dto.IngestionJobParameters;
import com.geointelli.ai.property.service.dto.IngestionJobParameters.StoredInputRef;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.IngestionJob;
import com.geointelli.ai.property.service.enums.ImportJobType;
import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.enums.IngestionJobStatus;
import com.geointelli.ai.property.service.mapper.IngestionJobMapper;
import com.geointelli.ai.property.service.service.CountyService;
import com.geointelli.ai.property.service.service.IngestionInputStore;
import com.geointelli.ai.property.service.service.IngestionInputStore.StoredInput;
import com.geointelli.ai.property.service.service.IngestionJobService;
import com.geointelli.ai.property.service.service.IngestionJobWorkerService;
import com.geointelli.ai.property.service.service.IngestionLaunchService;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import com.geointelli.ai.property.service.service.SchoolAssignmentService;
import com.geointelli.ai.property.service.service.SchoolScoreV2Service;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Rejects bad requests before anything is stored, copies the inputs into the store under the new job's
 * location, inserts the QUEUED job and nudges the worker. A retry copies the finished job and its checkpoint.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IngestionLaunchServiceImpl implements IngestionLaunchService {
    static final int ITEM_LIMIT = 1000;
    static final String INPUT_UNAVAILABLE = "INPUT_UNAVAILABLE";
    static final String INPUT_CHANGED = "INPUT_CHANGED";
    static final String DATASET_JOB_ACTIVE = "DATASET_JOB_ACTIVE";
    /** Table of migration V48 that market evidence imports write. */
    static final String MARKET_EVIDENCE_TABLE = "market_evidence_observations";
    /** Table of migration V60 that rent evidence imports write. */
    static final String RENT_EVIDENCE_TABLE = "rent_evidence_observations";
    private static final CSVFormat HEADER_FORMAT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
    private static final java.util.regex.Pattern REFERENCE_FILE_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_.-]{1,120}\\.csv");
    /** FLDOE school grades are Florida's: their load must be for this state. */
    static final String FLORIDA_FIPS = "12";
    private static final java.util.regex.Pattern FIPS5 = java.util.regex.Pattern.compile("[0-9]{5}");
    /** Tables of migration V49 that the school scoring jobs write. */
    static final List<String> SCHOOL_SCORING_TABLES = List.of("property_school_assignments", "property_school_scores");

    private final IngestionJobService jobService;
    private final IngestionInputStore inputStore;
    private final IngestionJobWorkerService workerService;
    private final IngestionJobMapper mapper;
    private final CountyService countyService;
    private final IngestionProperties properties;
    private final ObjectMapper objectMapper;
    private final ReferenceDataScopeService referenceScopes;
    private final SchoolAssignmentService schoolAssignments;
    private final SchoolScoreV2Service schoolScores;

    @Override
    public InputSource upload(MultipartFile file, String name) {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("The uploaded file " + name + " is empty");
        return new InputSource() {
            @Override public String name() { return name; }
            @Override public long size() { return file.getSize(); }
            @Override public InputStream open() throws IOException { return file.getInputStream(); }
        };
    }

    @Override
    public InputSource staged(String relativePath, String name) {
        Path file = stagedPath(relativePath);
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new IllegalArgumentException("Staged file not found: " + relativePath);
        }
        return pathSource(file, name);
    }

    @Override
    public List<InputSource> uploadedFolder(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) throw new IllegalArgumentException("No files were uploaded");
        Set<String> known = folderFileNames();
        List<InputSource> inputs = new ArrayList<>();
        for (MultipartFile file : files) {
            String name = file.getOriginalFilename() == null ? "" : Path.of(file.getOriginalFilename()).getFileName().toString();
            if (!known.contains(name)) {
                throw new IllegalArgumentException("Unexpected file " + name + "; a folder import accepts " + known);
            }
            inputs.add(upload(file, name));
        }
        return inputs;
    }

    @Override
    public List<InputSource> stagedFolder(String relativePath) {
        Path folder = stagedPath(relativePath);
        if (!Files.isDirectory(folder)) throw new IllegalArgumentException("Staged folder not found: " + relativePath);
        List<InputSource> inputs = new ArrayList<>();
        for (String name : folderFileNames()) {
            Path file = folder.resolve(name);
            if (Files.isRegularFile(file)) inputs.add(pathSource(file, name));
        }
        return inputs;
    }

    @Override
    public ImportJobDTO startCsv(IngestionDataset dataset, String county, String state, List<InputSource> inputs,
            String createdBy) {
        if (dataset == null || dataset.getJobType() != ImportJobType.CSV_IMPORT) {
            throw new IllegalArgumentException("Not a CSV dataset: " + dataset);
        }
        County resolved = resolveCounty(dataset, county, state);
        validateInputs(dataset, inputs);
        if (dataset == IngestionDataset.MARKET_EVIDENCE) {
            if (!referenceScopes.hasTable(MARKET_EVIDENCE_TABLE)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The table " + MARKET_EVIDENCE_TABLE + " is missing: apply migration V48 first");
            }
            // Two imports at once could both insert the same new observation: one at a time
            requireNoActiveJob(dataset);
        }
        if (dataset == IngestionDataset.RENT_EVIDENCE) {
            if (!referenceScopes.hasTable(RENT_EVIDENCE_TABLE)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The table " + RENT_EVIDENCE_TABLE + " is missing: apply migration V60 first");
            }
            // Same reason as market evidence: two imports could both insert the same new observation
            requireNoActiveJob(dataset);
        }

        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.CSV_IMPORT);
        job.setDataset(dataset);
        job.setStatus(IngestionJobStatus.QUEUED);
        job.setSourceCounty(trimToNull(county));
        job.setSourceState(trimToNull(state));
        job.setCounty(resolved);
        job.setCreatedBy(createdBy);
        storeInputs(job, inputs, null);
        return queue(job);
    }

    @Override
    public ImportJobDTO startReference(IngestionDataset dataset, String county, String state, InputSource input,
            LocalDate downloadedOn, String createdBy) {
        if (dataset == null || !dataset.isReferenceData()) {
            throw new IllegalArgumentException("Not a reference dataset: " + dataset);
        }
        if (state == null || state.isBlank()) throw new IllegalArgumentException("sourceState is required");
        if (downloadedOn == null) {
            throw new IllegalArgumentException("downloadedOn (yyyy-MM-dd) is required: the date the source was downloaded");
        }
        if (downloadedOn.isAfter(LocalDate.now())) throw new IllegalArgumentException("downloadedOn is in the future");
        if (input == null) throw new IllegalArgumentException("Upload 'file' or name a staged file");
        if (!REFERENCE_FILE_NAME.matcher(input.name()).matches()) {
            throw new IllegalArgumentException("The file name must be a .csv name of letters, digits, '-', '_' or '.'");
        }
        if (input.size() <= 0) throw new IllegalArgumentException("The file " + input.name() + " is empty");

        County resolved = null;
        String scope;
        try {
            if (dataset == IngestionDataset.FLOOD_ZONES) {
                if (county == null || county.isBlank()) {
                    throw new IllegalArgumentException("county is required for flood-zones: one county file per job");
                }
                resolved = countyService.resolve(county, state);
                scope = referenceScopes.countyFips(resolved.getId()).orElseThrow(() -> new IllegalArgumentException(
                    "The county " + county.trim() + " has no FIPS code (counties.fips_code)"));
            } else {
                if (county != null && !county.isBlank()) {
                    throw new IllegalArgumentException(dataset.getPathSegment() + " loads a whole state; omit county");
                }
                scope = referenceScopes.stateFips(state).orElseThrow(() -> new IllegalArgumentException(
                    "Unknown state " + state.trim() + ", or none of its counties has a FIPS code"));
            }
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, unavailable.getMessage());
        }
        String migration = ReferenceDataSql.requiredMigration(dataset);
        if (migration != null && !referenceScopes.hasTable(ReferenceDataSql.targetTable(dataset))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "The table " + ReferenceDataSql.targetTable(dataset) + " is missing: apply migration " + migration + " first");
        }
        if (dataset == IngestionDataset.SCHOOL_GRADES && !FLORIDA_FIPS.equals(scope)) {
            throw new IllegalArgumentException("school-grades loads the FLDOE (Florida) file: use sourceState FL");
        }
        validateReferenceInput(dataset, input, scope);
        if (dataset != IngestionDataset.FLOOD_ZONES) requireNoActiveJob(dataset);

        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.REFERENCE_DATA_IMPORT);
        job.setDataset(dataset);
        job.setStatus(IngestionJobStatus.QUEUED);
        job.setSourceCounty(resolved == null ? null : county.trim());
        job.setSourceState(state.trim());
        job.setCounty(resolved);
        job.setCreatedBy(createdBy);
        storeInputs(job, List.of(input), downloadedOn.toString());
        return queue(job);
    }

    @Override
    public ImportJobDTO startApi(IngestionDataset dataset, String createdBy) {
        if (dataset == null || dataset.getJobType() != ImportJobType.PROPERTY_INGESTION) {
            throw new IllegalArgumentException("Not an API dataset: " + dataset);
        }
        requireNoActiveJob(dataset);
        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.PROPERTY_INGESTION);
        job.setDataset(dataset);
        job.setStatus(IngestionJobStatus.QUEUED);
        job.setCounty(countyService.miamiDade());
        job.setSourceCounty("Miami-Dade");
        job.setSourceState("FL");
        job.setInputStorage("NONE");
        job.setCreatedBy(createdBy);
        return queue(job);
    }

    @Override
    public ImportJobDTO startSchoolScoring(IngestionDataset dataset, String fips5, String createdBy) {
        if (dataset == null || !dataset.isSchoolScoring()) {
            throw new IllegalArgumentException("Not a school scoring dataset: " + dataset);
        }
        String scope = fips5 == null || fips5.isBlank() ? null : fips5.trim();
        if (scope != null && !FIPS5.matcher(scope).matches()) {
            throw new IllegalArgumentException("fips5 must be the 5-digit FIPS code of a county, for example 12086");
        }
        for (String table : SCHOOL_SCORING_TABLES) {
            if (!referenceScopes.hasTable(table)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The table " + table + " is missing: apply migration V49 first");
            }
        }
        boolean assign = dataset == IngestionDataset.SCHOOL_ASSIGNMENT;
        List<SchoolAssignmentService.SchoolCounty> counties = assign
            ? schoolAssignments.countiesToAssign(scope) : schoolScores.countiesToScore(scope);
        if (counties.isEmpty()) {
            if (scope != null && !schoolAssignments.countyExists(scope)) {
                throw new IllegalArgumentException("No county has the FIPS code " + scope);
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, assign
                ? (scope == null ? "No county has both attendance zones and properties"
                    : "The county " + scope + " has no attendance zones or no properties")
                    + ": load school-zones (SCRUM-202) first"
                : (scope == null ? "No county has school assignments" : "The county " + scope + " has no school assignments")
                    + ": run POST /api/property-school-analysis/assign first");
        }
        requireNoActiveJob(dataset);

        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.SCHOOL_SCORING);
        job.setDataset(dataset);
        job.setStatus(IngestionJobStatus.QUEUED);
        if (scope != null) {
            SchoolAssignmentService.SchoolCounty county = counties.get(0);
            job.setCounty(countyService.resolve(county.name(), county.state()));
            job.setSourceCounty(county.name());
            job.setSourceState(county.state());
        }
        job.setInputStorage("NONE");
        job.setCreatedBy(createdBy);
        return queue(job);
    }

    @Override
    public ImportJobDTO startRecordedSalePrices(YearMonth from, YearMonth to, String createdBy) {
        if (from == null || to == null) throw new IllegalArgumentException("from and to are required (yyyy-MM)");
        if (from.isBefore(YearMonth.from(RecordedSaleRules.EARLIEST_SALE))) {
            throw new IllegalArgumentException("from must be 1900-01 or later");
        }
        if (to.isBefore(from)) throw new IllegalArgumentException("to must not be before from");
        YearMonth current = YearMonth.now(RecordedSaleRules.ZONE);
        if (to.isAfter(current)) throw new IllegalArgumentException("to must not be after the current month " + current);
        if (!referenceScopes.hasTable(MARKET_EVIDENCE_TABLE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "The table " + MARKET_EVIDENCE_TABLE + " is missing: apply migration V48 first");
        }
        requireNoActiveJob(IngestionDataset.RECORDED_SALE_PRICES);

        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(ImportJobType.RECORDED_SALE_STATISTICS);
        job.setDataset(IngestionDataset.RECORDED_SALE_PRICES);
        job.setStatus(IngestionJobStatus.QUEUED);
        job.setInputStorage("NONE");
        job.setParametersJson(objectMapper.createObjectNode().put("from", from.toString()).put("to", to.toString())
            .toString());
        job.setCreatedBy(createdBy);
        return queue(job);
    }

    @Override
    public ImportJobDTO retry(UUID jobId, String createdBy) {
        IngestionJob previous = jobService.find(jobId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ingestion job not found"));
        String blocked = mapper.retryBlockedReason(previous.getStatus(), jobService.hasActiveRetry(jobId),
            previous.getInputStorage(), previous.getInputScope());
        if (blocked != null) throw refused(blocked, previous);
        if (previous.getJobType() == ImportJobType.PROPERTY_INGESTION) requireNoActiveJob(previous.getDataset());
        verifyInputs(previous);

        IngestionJob job = new IngestionJob();
        job.setId(UUID.randomUUID());
        job.setJobType(previous.getJobType());
        job.setDataset(previous.getDataset());
        job.setStatus(IngestionJobStatus.QUEUED);
        job.setSourceCounty(previous.getSourceCounty());
        job.setSourceState(previous.getSourceState());
        job.setCounty(previous.getCounty());
        job.setInputStorage(previous.getInputStorage());
        job.setInputLocation(previous.getInputLocation());
        job.setInputScope(previous.getInputScope());
        job.setParametersJson(previous.getParametersJson());
        job.setAttempt(previous.getAttempt() + 1);
        job.setRetryOfJobId(previous.getId());
        job.setCreatedBy(createdBy);
        if (previous.getJobType() == ImportJobType.CSV_IMPORT) {
            // Resume: keep what was counted and committed; the failed count belongs to the previous attempt.
            job.setCheckpointJson(previous.getCheckpointJson());
            job.setCurrentStep(previous.getCurrentStep());
            job.setTotal(previous.getTotal());
            job.setSucceeded(previous.getSucceeded());
            job.setSkipped(previous.getSkipped());
            job.setProcessed(previous.getSucceeded() + previous.getSkipped());
        }
        return queue(job);
    }

    @Override
    public ImportJobDTO get(UUID jobId) {
        IngestionJob job = jobService.find(jobId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Ingestion job not found"));
        ImportJobDTO dto = mapper.toDTO(job);
        dto.setItems(jobService.items(jobId, ITEM_LIMIT));
        return dto;
    }

    /**
     * Properties and folder imports may create the county; the related files need it to exist already. A
     * dataset that does not belong to one county (market or rent evidence) runs without one and returns null; its
     * optional county label needs its state, and the state needs a county.
     */
    private County resolveCounty(IngestionDataset dataset, String county, String state) {
        boolean countyGiven = county != null && !county.isBlank();
        boolean stateGiven = state != null && !state.isBlank();
        boolean given = countyGiven && stateGiven;
        if (!dataset.requiresCounty()) {
            if (countyGiven != stateGiven) {
                throw new IllegalArgumentException("county and sourceState go together: give both or neither");
            }
            return given ? countyService.resolve(county, state) : null;
        }
        if (!given) {
            throw new IllegalArgumentException("county and sourceState are required");
        }
        if (dataset == IngestionDataset.PROPERTIES || dataset == IngestionDataset.FOLDER) {
            countyService.ensureExists(county, state);
        }
        return countyService.resolve(county, state);
    }

    private void validateInputs(IngestionDataset dataset, List<InputSource> inputs) {
        if (inputs == null || inputs.isEmpty()) throw new IllegalArgumentException("At least one input file is required");
        Set<String> names = new HashSet<>();
        for (InputSource input : inputs) {
            if (!names.add(input.name())) throw new IllegalArgumentException("Duplicate input file " + input.name());
            if (input.size() <= 0) throw new IllegalArgumentException("The file " + input.name() + " is empty");
        }
        if (dataset == IngestionDataset.FOLDER) {
            for (IngestionDataset required : IngestionDataset.FOLDER_REQUIRED) {
                requireFile(names, required.getFileName());
            }
            requireFile(names, IngestionDataset.PROPERTY_OWNER_FILE);
        } else {
            requireFile(names, dataset.getFileName());
            if (dataset == IngestionDataset.OWNERS) requireFile(names, IngestionDataset.PROPERTY_OWNER_FILE);
        }
        for (InputSource input : inputs) {
            validateHeader(input, requiredHeaders(input.name()));
        }
    }

    private void requireFile(Set<String> names, String fileName) {
        if (!names.contains(fileName)) throw new IllegalArgumentException("Missing file " + fileName);
    }

    private List<String> requiredHeaders(String fileName) {
        if (IngestionDataset.PROPERTY_OWNER_FILE.equals(fileName)) return IngestionDataset.PROPERTY_OWNER_HEADERS;
        for (IngestionDataset dataset : IngestionDataset.values()) {
            if (fileName.equals(dataset.getFileName())) return dataset.getRequiredHeaders();
        }
        throw new IllegalArgumentException("Unexpected file " + fileName);
    }

    private void validateHeader(InputSource input, List<String> required) {
        Map<String, Integer> header;
        try (Reader reader = new java.io.InputStreamReader(input.open(), StandardCharsets.UTF_8);
                CSVParser parser = HEADER_FORMAT.parse(reader)) {
            header = parser.getHeaderMap();
        } catch (IOException | IllegalArgumentException unreadable) {
            throw new IllegalArgumentException("The file " + input.name() + " is not a readable CSV: " + unreadable.getMessage());
        }
        List<String> missing = required.stream().filter(column -> !header.containsKey(column)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("The file " + input.name() + " is missing the columns " + missing);
        }
    }

    /**
     * Checks a reference file before anything is stored: the columns the importer reads, and that its first row
     * belongs to the county (flood zones) or state the job replaces.
     */
    private void validateReferenceInput(IngestionDataset dataset, InputSource input, String scope) {
        validateHeader(input, dataset.getRequiredHeaders());
        CSVRecord first;
        try (Reader reader = new java.io.InputStreamReader(input.open(), StandardCharsets.UTF_8);
                CSVParser parser = HEADER_FORMAT.parse(reader)) {
            var records = parser.iterator();
            if (!records.hasNext()) throw new IllegalArgumentException("The file " + input.name() + " has no data rows");
            first = records.next();
        } catch (IOException | java.io.UncheckedIOException | IllegalStateException unreadable) {
            throw new IllegalArgumentException("The file " + input.name() + " is not a readable CSV: " + unreadable.getMessage());
        }
        if (dataset == IngestionDataset.SCHOOL_GRADES) {
            // FLDOE ids carry a district, not a state; the state was checked above.
            if (!first.get("state_school_id").trim().matches("\\d{2}-\\d{4}")) {
                throw new IllegalArgumentException("The file " + input.name() + " is not an FLDOE school grades file: "
                    + "state_school_id must be DD-SSSS");
            }
            return;
        }
        String key = switch (dataset) {
            case FLOOD_ZONES -> first.get("fips5");
            case CENSUS_TRACTS -> first.get("tract_fips");
            case NRI_TRACTS -> first.get("TRACTFIPS");
            case STORM_EVENTS -> String.format("%2s", first.get("STATE_FIPS").trim()).replace(' ', '0');
            case SCHOOLS, SCHOOL_ZONES -> first.get("fips5");
            case PLACES -> first.get("geoid");
            case ZCTA, NEIGHBORHOODS, BUILDING_PERMITS -> first.get("state_fips");
            case PLACE_CRIME_RATES -> first.get("place_geoid");
            case DEVELOPMENT_PERMITS, TRANSIT_STOPS, TRANSIT_ROUTES -> first.get("county_fips5");
            default -> "";
        };
        boolean matches = dataset == IngestionDataset.FLOOD_ZONES ? scope.equals(key.trim()) : key.trim().startsWith(scope);
        if (!matches) {
            throw new IllegalArgumentException("The file " + input.name() + " is for " + key.trim() + ", not "
                + (dataset == IngestionDataset.FLOOD_ZONES ? "the county " : "the state ") + scope);
        }
    }

    private void storeInputs(IngestionJob job, List<InputSource> inputs, String downloadedOn) {
        String location = inputStore.locationFor(job.getId());
        List<StoredInputRef> stored = new ArrayList<>();
        try {
            for (InputSource input : inputs) {
                try (InputStream content = input.open()) {
                    StoredInput copy = inputStore.store(location, input.name(), content, input.size());
                    stored.add(new StoredInputRef(input.name(), copy.size(), copy.etag()));
                }
            }
        } catch (IOException error) {
            inputStore.deleteAll(location);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The input files could not be stored");
        }
        job.setInputStorage(inputStore.storageType());
        job.setInputLocation(location);
        job.setInputScope(inputStore.scope());
        job.setParametersJson(json(new IngestionJobParameters(stored, downloadedOn)));
        if ("LOCAL".equals(job.getInputStorage())) {
            // Nobody else can run it: give up if this instance does not claim it in time.
            job.setLeaseExpiresAt(Instant.now().plusSeconds(properties.getJobs().getQueueDeadlineSeconds()));
        }
    }

    private ImportJobDTO queue(IngestionJob job) {
        IngestionJob saved;
        try {
            saved = jobService.create(job);
        } catch (RuntimeException error) {
            if (job.getInputLocation() != null) inputStore.deleteAll(job.getInputLocation());
            throw error;
        }
        try {
            workerService.poll();
        } catch (RuntimeException error) {
            log.warn("Ingestion job {} queued; the poller will pick it up", saved.getId());
        }
        return mapper.toDTO(saved);
    }

    private void requireNoActiveJob(IngestionDataset dataset) {
        if (jobService.hasActive(dataset)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, DATASET_JOB_ACTIVE
                + ": an ingestion job for " + dataset + " is already queued or running");
        }
    }

    /** The stored inputs must still be the ones the previous attempt read. */
    private void verifyInputs(IngestionJob previous) {
        if ("NONE".equals(previous.getInputStorage())) return;
        IngestionJobParameters parameters;
        try {
            parameters = objectMapper.readValue(previous.getParametersJson(), IngestionJobParameters.class);
        } catch (JsonProcessingException | IllegalArgumentException invalid) {
            throw refused(INPUT_UNAVAILABLE, previous);
        }
        for (StoredInputRef input : parameters.inputs()) {
            Optional<StoredInput> current = inputStore.describe(previous.getInputLocation(), input.name());
            if (current.isEmpty()) throw refused(INPUT_UNAVAILABLE, previous);
            if (current.get().size() != input.size() || !Objects.equals(current.get().etag(), input.etag())) {
                throw refused(INPUT_CHANGED, previous);
            }
        }
    }

    private ResponseStatusException refused(String code, IngestionJob job) {
        String explanation = switch (code) {
            case IngestionJobMapper.JOB_NOT_FINISHED -> "the job is still queued or running";
            case IngestionJobMapper.JOB_COMPLETED -> "the job completed; start a new import instead";
            case IngestionJobMapper.RETRY_ALREADY_ACTIVE -> "a retry of this job is already queued or running";
            case IngestionJobMapper.INPUT_ON_OTHER_INSTANCE -> "its input files are stored on instance "
                + job.getInputScope() + "; retry from that instance or start a new import";
            case INPUT_UNAVAILABLE -> "its input files are no longer available; start a new import";
            case INPUT_CHANGED -> "its input files changed since the job ran; start a new import";
            default -> "the job cannot be retried";
        };
        return new ResponseStatusException(HttpStatus.CONFLICT, code + ": " + explanation);
    }

    private Path stagedPath(String relativePath) {
        String staging = properties.getInput().getStagingDirectory();
        if (staging == null || staging.isBlank()) {
            throw new IllegalArgumentException("Staged inputs are disabled; upload the file instead");
        }
        if (relativePath == null || relativePath.isBlank()) throw new IllegalArgumentException("A staged name is required");
        Path base = Path.of(staging).toAbsolutePath().normalize();
        Path resolved = base.resolve(relativePath).normalize();
        if (!resolved.startsWith(base) || resolved.equals(base)) {
            throw new IllegalArgumentException("Staged names must stay inside the staging directory");
        }
        return resolved;
    }

    private InputSource pathSource(Path file, String name) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        return new InputSource() {
            @Override public String name() { return name; }
            @Override public long size() { return size; }
            @Override public InputStream open() throws IOException { return Files.newInputStream(file); }
        };
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static Set<String> folderFileNames() {
        Set<String> names = new HashSet<>();
        for (IngestionDataset dataset : IngestionDataset.FOLDER_ORDER) names.add(dataset.getFileName());
        names.add(IngestionDataset.PROPERTY_OWNER_FILE);
        return names;
    }

    private String json(IngestionJobParameters parameters) {
        try {
            return objectMapper.writeValueAsString(parameters);
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
