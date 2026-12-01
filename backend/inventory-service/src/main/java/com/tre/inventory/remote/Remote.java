package com.tre.inventory.remote;

import com.tre.commons.feign.RemoteCalls;
import com.tre.inventory.remote.OrganizationClient.TransferRoute;
import org.springframework.stereotype.Component;

/** Synchronous calls inventory makes (circuit breaker and retries via {@link RemoteCalls}). All are reads. */
@Component
public class Remote {

    private final OrganizationClient organization;
    private final RemoteCalls calls;

    Remote(OrganizationClient organization, RemoteCalls calls) {
        this.organization = organization;
        this.calls = calls;
    }

    public TransferRoute route(long fromLocationId, long toLocationId) {
        return calls.call("organization", true, () -> organization.checkRoute(fromLocationId, toLocationId));
    }
}
