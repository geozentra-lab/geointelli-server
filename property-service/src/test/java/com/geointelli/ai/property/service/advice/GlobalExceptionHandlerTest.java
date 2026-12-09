package com.geointelli.ai.property.service.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.exception.ImageStorageException;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * SCRUM-213: a 500 returns a generic message with a reference and never the exception text (SQL, constraint names,
 * data values); the server log gets the same reference with the stack trace. The 400, 404 and ResponseStatusException
 * messages are written for the caller and stay as they are.
 */
class GlobalExceptionHandlerTest {

    /** The message of the sign-up failure in the ticket, with SQL, a constraint name and an email. */
    private static final String SQL_ERROR = "JDBC exception executing SQL [INSERT INTO users (keycloak_user_id, "
            + "username, email) VALUES (?, ?, ?) ON CONFLICT (keycloak_user_id) DO NOTHING] [ERROR: duplicate key "
            + "value violates unique constraint \"users_email_key\" Detail: Key (email)=(jane@example.com) already "
            + "exists.]";

    private static final Pattern REFERENCE = Pattern.compile("Something went wrong\\. Reference: ([0-9a-f]{8})");

    private final Logger handlerLog = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();
    private MockMvc mvc;

    /** Endpoints that throw what the handler has to turn into a response. */
    @RestController
    static class FailingController {

        @GetMapping("/test/sql")
        String sql() {
            throw new IllegalStateException(SQL_ERROR);
        }

        @GetMapping("/test/image")
        String image() {
            throw new ImageStorageException("Failed to upload s3://geointelli-photos/private/key.jpg");
        }

        @GetMapping("/test/bad")
        String bad() {
            throw new IllegalArgumentException("county is required");
        }

        @GetMapping("/test/missing")
        String missing() {
            throw new PropertyNotFoundException("Property 12 not found");
        }

        @GetMapping("/test/conflict")
        String conflict() {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A refresh is already running");
        }
    }

    @BeforeEach
    void setUp() {
        logged.start();
        handlerLog.addAppender(logged);
        mvc = MockMvcBuilders.standaloneSetup(new FailingController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        handlerLog.detachAppender(logged);
    }

    private static String reference(String body) {
        Matcher matcher = REFERENCE.matcher(body);
        assertThat(matcher.find()).as("generic message with a reference in %s", body).isTrue();
        return matcher.group(1);
    }

    @Test
    @DisplayName("An unexpected error is a 500 with a reference, without SQL, constraint names or data")
    void unexpectedErrorHidesDetails() throws Exception {
        String body = mvc.perform(get("/test/sql").queryParam("email", "jane@example.com"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.error").value("Internal Server Error"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("INSERT", "users_email_key", "jane@example.com", "JDBC",
                "IllegalStateException");
        String reference = reference(body);

        assertThat(logged.list).hasSize(1);
        ILoggingEvent event = logged.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains(reference, "GET /test/sql")
                .doesNotContain("jane@example.com");
        assertThat(event.getThrowableProxy()).isNotNull();
        assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
        assertThat(event.getThrowableProxy().getMessage()).isEqualTo(SQL_ERROR);
        assertThat(event.getThrowableProxy().getStackTraceElementProxyArray()).isNotEmpty();
    }

    @Test
    @DisplayName("Each 500 gets its own reference")
    void newReferenceEachTime() throws Exception {
        String first = reference(mvc.perform(get("/test/sql")).andReturn().getResponse().getContentAsString());
        String second = reference(mvc.perform(get("/test/sql")).andReturn().getResponse().getContentAsString());

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    @DisplayName("An image storage error is a 500 with a reference, without the exception text")
    void imageErrorHidesDetails() throws Exception {
        String body = mvc.perform(get("/test/image"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Image Storage Error"))
                .andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("s3://", "private/key.jpg");
        assertThat(logged.list).hasSize(1);
        assertThat(logged.list.get(0).getFormattedMessage()).contains(reference(body));
    }

    @Test
    @DisplayName("400, 404 and ResponseStatusException messages are unchanged and not logged as errors")
    void callerMessagesUnchanged() throws Exception {
        mvc.perform(get("/test/bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("county is required"));
        mvc.perform(get("/test/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Property 12 not found"));
        mvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A refresh is already running"));

        assertThat(logged.list).isEmpty();
    }
}
