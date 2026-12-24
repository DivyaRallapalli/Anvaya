package com.anvaya.web;

import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.ApiValues;
import com.anvaya.config.http.Problems;
import com.anvaya.identity.api.CollectorPrincipal;
import com.anvaya.participants.api.ParticipantAccess;
import com.anvaya.validation.TextPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/participants")
class ParticipantController {
    record CreateRequest(String name, String contactEmail, String contactPhone) {
        @Override public String toString() { return "ParticipantCreate[redacted]"; }
    }
    record UpdateRequest(String name, @JsonProperty(required = true) String contactEmail,
                         @JsonProperty(required = true) String contactPhone) {
        @Override public String toString() { return "ParticipantUpdate[redacted]"; }
    }

    private final ParticipantAccess participants;
    private final Problems problems;

    ParticipantController(ParticipantAccess participants, Problems problems) {
        this.participants = participants;
        this.problems = problems;
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<ParticipantAccess.Profile> createParticipant(@RequestBody CreateRequest input,
                                                                HttpServletRequest request) {
        noQuery(request);
        var created = participants.create(owner(), validate(input.name(), input.contactEmail(), input.contactPhone()));
        return ResponseEntity.created(URI.create("/api/v1/participants/" + created.id())).body(created);
    }

    @GetMapping
    ParticipantAccess.Page listParticipants(HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of());
        return participants.list(owner(), pagination.page(), pagination.size());
    }

    @GetMapping("/{p}")
    ResponseEntity<?> getParticipant(@PathVariable String p, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return participants.get(owner(), id(p)).<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> missing(request));
    }

    @PutMapping(value = "/{p}", consumes = "application/json")
    ResponseEntity<?> updateParticipant(@PathVariable String p, @RequestBody UpdateRequest input,
                                        HttpServletRequest request) {
        noQuery(request);
        return participants.update(owner(), id(p), validate(input.name(), input.contactEmail(), input.contactPhone()))
                .<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> missing(request));
    }

    private ResponseEntity<?> missing(HttpServletRequest request) {
        return problems.response(request, Problems.Code.RESOURCE_NOT_FOUND, List.of());
    }

    private static long owner() { return CollectorPrincipal.current().id(); }

    private static long id(String value) {
        try { return ApiValues.positive(value); }
        catch (IllegalArgumentException | ArithmeticException failure) { throw ApiInputException.malformed(); }
    }

    private static void noQuery(HttpServletRequest request) {
        if (request.getQueryString() != null) throw ApiInputException.malformed();
    }

    private static void emptyBody(HttpServletRequest request) throws IOException {
        if (request.getInputStream().read() != -1) throw ApiInputException.malformed();
    }

    static ParticipantAccess.Input validate(String name, String email, String phone) {
        if (name == null || TextPolicy.trim(name).isEmpty() || name.codePointCount(0, name.length()) > 120)
            throw ApiInputException.invalidField("name");
        if (email != null && !TextPolicy.supportedEmail(email))
            throw ApiInputException.invalidField("contactEmail");
        if (phone != null && (phone.length() > 32 || !phone.matches("[0-9+ ()-]+") || !phone.matches(".*[0-9].*")))
            throw ApiInputException.invalidField("contactPhone");
        return new ParticipantAccess.Input(name, email, phone);
    }
}
