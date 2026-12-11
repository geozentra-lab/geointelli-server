# Error responses (SCRUM-213)

Every error of property-service is an `ApiError` JSON body, built by `GlobalExceptionHandler`:

```json
{ "status": 404, "error": "Not Found", "message": "Property 12 not found", "timestamp": "2026-12-07T10:15:30Z" }
```

| Status | When | `message` |
|---|---|---|
| 400 | invalid or missing parameter, invalid JSON body (`IllegalArgumentException`, binding errors) | written for the caller, returned as it is |
| 404 | resource not found (`ResourceNotFoundException`) | written for the caller, returned as it is |
| other 4xx | `ResponseStatusException` (e.g. 409 a refresh is already running) | its reason, returned as it is |
| 500 | any unexpected error, image storage or download error | **always** `Something went wrong. Reference: <id>` |

## 500: no details to the caller

An unexpected exception's text can hold SQL, table, column and constraint names, or data values (an email). It is
never returned. The caller gets only a generic message and an 8-character reference, e.g.
`Something went wrong. Reference: a1b2c3d4`. `error` keeps its label (`Internal Server Error`, `Image Storage Error`,
`Image Download Error`).

The server log gets one `ERROR` line with the same reference, the request method and path (not the query string,
which can hold personal data) and the full stack trace:

```
ERROR c.g.a.p.s.advice.GlobalExceptionHandler : Unexpected error, reference a1b2c3d4: POST /api/users/register
org.springframework.orm.jpa.JpaSystemException: JDBC exception executing SQL ...
```

To find the cause of an error a user reports, search the log for its reference.

## Code

* `GlobalExceptionHandler.internalError` — the one place every 500 is built.
* Test: `GlobalExceptionHandlerTest` — a 500 whose message holds SQL and an email returns the reference and none of
  them, and the log has the same reference with the stack trace; 400, 404 and 409 messages are unchanged.
