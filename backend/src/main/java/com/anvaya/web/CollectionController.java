package com.anvaya.web;

import com.anvaya.collections.api.CollectionAccess;
import com.anvaya.config.http.*;
import com.anvaya.validation.TextPolicy;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1/collections")
class CollectionController {
    static class CreateRequest {
        public String groupId;
        public String title;
        public String amountPaise;
        public String dueDate;
        private List<String> participantIds;
        @JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
        public void setParticipantIds(List<String> participantIds) {
            this.participantIds = participantIds;
        }
    }
    record UpdateRequest(String expectedDraftVersion, String title, String amountPaise, String dueDate, List<String> participantIds) {}
    record ActivationRequest(String reviewedDraftVersion) {}
    private final CollectionAccess collections;
    private final Problems problems;
    CollectionController(CollectionAccess collections, Problems problems) {
        this.collections = collections;
        this.problems = problems;
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<CollectionAccess.Collection> createCollection(@RequestBody CreateRequest input, HttpServletRequest request) {
        noQuery(request);
        if (input.groupId == null) throw ApiInputException.invalidField("groupId");
        var draft = collections.create(owner(), id(input.groupId), terms(input.title, input.amountPaise, input.dueDate),
                input.participantIds == null ? null : selection(input.participantIds));
        return ResponseEntity.created(URI.create("/api/v1/collections/" + draft.id())).body(draft);
    }

    @PutMapping(value = "/{c}/draft", consumes = "application/json")
    CollectionAccess.Collection editDraft(@PathVariable String c, @RequestBody UpdateRequest input, HttpServletRequest request) {
        noQuery(request);
        long version;
        try { version = ApiValues.version(input.expectedDraftVersion()); }
        catch (RuntimeException invalid) { throw ApiInputException.invalidField("expectedDraftVersion"); }
        return collections.edit(owner(), id(c), version, terms(input.title(), input.amountPaise(), input.dueDate()), selection(input.participantIds()));
    }

    @GetMapping
    CollectionAccess.Page listCollections(HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of("status"));
        String status = request.getParameter("status");
        if (status != null && !Set.of("DRAFT", "ACTIVATED").contains(status)) throw ApiInputException.malformed();
        return collections.list(owner(), pagination.page(), pagination.size(), "ACTIVATED".equals(status));
    }

    @GetMapping("/{c}")
    CollectionAccess.Collection getCollection(@PathVariable String c, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return collections.get(owner(), id(c));
    }

    @GetMapping("/{c}/preview")
    CollectionAccess.Preview previewCollection(@PathVariable String c, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return collections.preview(owner(), id(c));
    }

    @PostMapping(value = "/{c}/activate", consumes = "application/json")
    CollectionAccess.ActivationResult activateCollection(@PathVariable String c, @RequestBody ActivationRequest input,
                                                        HttpServletRequest request) {
        noQuery(request);
        long version;
        try { version = ApiValues.version(input.reviewedDraftVersion()); }
        catch (RuntimeException invalid) { throw ApiInputException.invalidField("reviewedDraftVersion"); }
        return collections.activate(owner(), id(c), version);
    }

    @ExceptionHandler(CollectionAccess.Rejection.class)
    ResponseEntity<Problems.Problem> rejected(CollectionAccess.Rejection failure, HttpServletRequest request) {
        var code = Problems.Code.valueOf(failure.reason().name());
        var issues = code == Problems.Code.INVALID_PARTICIPANT_SELECTION
                ? List.of(new Problems.Issue("participantIds", code.name(), "Select at most 500 unique group members."))
                : List.<Problems.Issue>of();
        return problems.response(request, code, issues);
    }

    private static CollectionAccess.Terms terms(String title, String amount, String date) {
        if (title == null || TextPolicy.trim(title).isEmpty() || title.codePointCount(0, title.length()) > 120)
            throw ApiInputException.invalidField("title");
        long paise;
        try { paise = ApiValues.positive(amount); }
        catch (RuntimeException invalid) { throw ApiInputException.invalidField("amountPaise"); }
        java.time.LocalDate due;
        try { due = ApiValues.date(date); }
        catch (RuntimeException invalid) { throw ApiInputException.invalidField("dueDate"); }
        return new CollectionAccess.Terms(title, paise, due);
    }

    private static List<Long> selection(List<String> ids) {
        if (ids == null) throw ApiInputException.invalidField("participantIds");
        if (ids.size() > 500) throw new CollectionAccess.Rejection(CollectionAccess.Reason.INVALID_PARTICIPANT_SELECTION);
        return ids.stream().map(ParticipantController::id).toList();
    }
}
