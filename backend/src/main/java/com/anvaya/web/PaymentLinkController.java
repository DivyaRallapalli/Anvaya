package com.anvaya.web;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.links.api.LinkAccess.Scope;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.web.ParticipantController.*;

@RestController
@RequestMapping("/api/v1/obligations/{o}")
class PaymentLinkController {
    private final LinkAccess links;

    PaymentLinkController(LinkAccess links) { this.links = links; }

    @GetMapping("/payment-link")
    LinkAccess.Link getPaymentLink(@PathVariable String o, HttpServletRequest request) throws IOException {
        noQuery(request);
        emptyBody(request);
        return links.latest(owner(), id(o));
    }

    @PostMapping("/payment-links/{l}/revoke")
    LinkAccess.Link revokePaymentLink(@PathVariable String o, @PathVariable String l, HttpServletRequest request)
            throws IOException {
        noQuery(request);
        emptyBody(request);
        return links.revoke(new Scope(owner(), id(o), id(l)));
    }

    @PostMapping("/payment-links/{l}/regenerate")
    @ResponseStatus(HttpStatus.CREATED)
    LinkAccess.Link regeneratePaymentLink(@PathVariable String o, @PathVariable String l, HttpServletRequest request)
            throws IOException {
        noQuery(request);
        emptyBody(request);
        return links.regenerate(new Scope(owner(), id(o), id(l)));
    }
}
