package com.anvaya.reminders.internal;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.obligations.api.ObligationLinkAccess;
import com.anvaya.obligations.api.ObligationReads;
import com.anvaya.reminders.api.Reminders;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Service;
import static com.anvaya.links.api.LinkAccess.Reason.*;

@Service
class ReminderService implements Reminders {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH);
    private final ObligationLinkAccess obligations;
    private final ObligationReads reads;
    private final LinkAccess links;

    ReminderService(ObligationLinkAccess obligations, ObligationReads reads, LinkAccess links) {
        this.obligations = obligations;
        this.reads = reads;
        this.links = links;
    }

    @Override
    public Reminder prepare(long owner, long obligation) {
        return validate(owner, obligation, null);
    }

    @Override
    public Reminder authorizeCopy(long owner, long obligation, long reviewedLinkId) {
        return validate(owner, obligation, reviewedLinkId);
    }

    private Reminder validate(long owner, long obligation, Long reviewedLinkId) {
        return links.retryLinkTransaction(() -> {
            // Shared locks conflict with financial and link mutations, but allow concurrent read checks.
            if (!obligations.lockOwned(owner, obligation, false))
                throw new LinkAccess.Rejection(RESOURCE_NOT_FOUND);
            if (!obligations.isPayable(owner, obligation))
                throw new LinkAccess.Rejection(OBLIGATION_NOT_PAYABLE);
            var link = links.reminderLink(owner, obligation, reviewedLinkId);
            var terms = reads.reminderTerms(owner, obligation).orElseThrow(() -> new LinkAccess.Rejection(RESOURCE_NOT_FOUND));
            String amount = new BigDecimal(terms.amountPaise()).movePointLeft(2).toPlainString();
            String message = "Reminder: Please pay ₹" + amount + " for " + terms.collectionTitle()
                    + ". Due date (IST): " + DATE.format(terms.dueDate()) + ". Payment request: "
                    + link.shareUrl();
            return new Reminder(Long.toString(obligation), link.id(), message, reads.asOf().instant());
        });
    }
}
