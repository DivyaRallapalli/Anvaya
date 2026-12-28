package com.anvaya.web;

import com.anvaya.config.http.ApiInputException;
import com.anvaya.config.http.ApiValues;
import com.anvaya.reminders.api.Reminders;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1/obligations/{o}/reminder")
class ReminderController {
    record AuthorizeCopy(String reviewedLinkId) {}
    private final Reminders reminders;

    ReminderController(Reminders reminders) { this.reminders = reminders; }

    @PostMapping("/prepare")
    Reminders.Reminder prepareReminder(@PathVariable String o, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return reminders.prepare(owner(), id(o));
    }

    @PostMapping(value = "/authorize-copy", consumes = "application/json")
    Reminders.Reminder authorizeReminderCopy(@PathVariable String o, @RequestBody AuthorizeCopy input,
                                             HttpServletRequest request) {
        noQuery(request);
        long reviewed;
        try { reviewed = ApiValues.positive(input.reviewedLinkId()); }
        catch (IllegalArgumentException | ArithmeticException invalid) {
            throw ApiInputException.invalidField("reviewedLinkId");
        }
        return reminders.authorizeCopy(owner(), id(o), reviewed);
    }
}
