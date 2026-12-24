package com.anvaya.web;

import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.ApiValues;
import com.anvaya.config.http.Problems;
import com.anvaya.participants.api.GroupAccess;
import com.anvaya.validation.TextPolicy;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1/groups")
class GroupController {
    record CreateRequest(String name) {}

    private final GroupAccess groups;
    private final Problems problems;

    GroupController(GroupAccess groups, Problems problems) {
        this.groups = groups;
        this.problems = problems;
    }

    @PostMapping(consumes = "application/json")
    ResponseEntity<GroupAccess.Group> createGroup(@RequestBody CreateRequest input, HttpServletRequest request) {
        noQuery(request);
        String name = input.name();
        if (name == null || TextPolicy.trim(name).isEmpty() || name.codePointCount(0, name.length()) > 120)
            throw ApiInputException.invalidField("name");
        var group = groups.create(owner(), name);
        return ResponseEntity.created(URI.create("/api/v1/groups/" + group.id())).body(group);
    }

    @GetMapping
    GroupAccess.Page listGroups(HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of());
        return groups.list(owner(), pagination.page(), pagination.size());
    }

    @GetMapping("/{g}")
    ResponseEntity<?> getGroup(@PathVariable String g, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return groups.get(owner(), id(g)).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> missing(request));
    }

    @GetMapping("/{g}/members")
    ResponseEntity<?> listMembers(@PathVariable String g, HttpServletRequest request) throws IOException {
        emptyBody(request);
        var pagination = ApiValues.Pagination.fromQuery(request.getParameterMap(), Set.of());
        return groups.members(owner(), id(g), pagination.page(), pagination.size())
                .<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> missing(request));
    }

    @PutMapping("/{g}/members/{p}")
    ResponseEntity<?> addMember(@PathVariable String g, @PathVariable String p, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return groups.add(owner(), id(g), id(p)).<ResponseEntity<?>>map(result ->
                ResponseEntity.status(result.created() ? 201 : 200).body(result.membership())).orElseGet(() -> missing(request));
    }

    @DeleteMapping("/{g}/members/{p}")
    ResponseEntity<?> removeMember(@PathVariable String g, @PathVariable String p, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return groups.remove(owner(), id(g), id(p)) ? ResponseEntity.noContent().build() : missing(request);
    }

    private ResponseEntity<?> missing(HttpServletRequest request) {
        return problems.response(request, Problems.Code.RESOURCE_NOT_FOUND, List.of());
    }
}
