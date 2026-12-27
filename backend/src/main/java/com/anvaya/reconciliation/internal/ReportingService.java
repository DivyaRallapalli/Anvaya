package com.anvaya.reconciliation.internal;

import com.anvaya.collections.api.CollectionAccess;
import com.anvaya.obligations.api.ObligationReads;
import com.anvaya.reconciliation.api.Reporting;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
class ReportingService implements Reporting {
    private final CollectionAccess collections;
    private final ObligationReads reads;
    ReportingService(CollectionAccess collections, ObligationReads reads) {
        this.collections=collections;
        this.reads=reads;
    }
    private void activated(long owner,long cycle) {
        collections.requireActivated(owner,cycle);
    }
    public Reconciliation reconciliation(long owner,long cycle) {
        var asOf=reads.asOf();
        activated(owner,cycle);
        var summary=reads.summary(owner,cycle,asOf.date());
        return new Reconciliation(Long.toString(cycle),asOf.instant(),asOf.date(),"INR",summary.totals(),summary.counts());
    }
    public ObligationReads.Page obligations(long owner,long cycle,int page,int size,String status) {
        var asOf=reads.asOf();
        activated(owner,cycle);
        return reads.list(owner,cycle,page,size,status,asOf.date());
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ObligationReads.Detail obligation(long owner,long id) {
        return reads.detail(owner,id,reads.asOf().date()).orElseThrow(() ->
                new CollectionAccess.Rejection(CollectionAccess.Reason.RESOURCE_NOT_FOUND));
    }
}
