package com.tre.commons.api;

import com.tre.commons.error.BusinessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** Validates page/size (size at most 200, architecture 02). */
public final class PageRequests {

    public static final int MAX_SIZE = 200;

    private PageRequests() {
    }

    public static PageRequest of(int page, int size, Sort sort) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw BusinessException.badRequest("VAL-400-PAGE", "page must be >= 0 and size between 1 and " + MAX_SIZE);
        }
        return PageRequest.of(page, size, sort);
    }
}
