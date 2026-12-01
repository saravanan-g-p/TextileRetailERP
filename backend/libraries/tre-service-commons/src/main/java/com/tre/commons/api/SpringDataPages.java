package com.tre.commons.api;

import java.util.function.Function;
import org.springframework.data.domain.Page;

/** Conversion from a Spring Data page; only for services that have spring-data on the classpath. */
public final class SpringDataPages {

    private SpringDataPages() {
    }

    public static <E, T> PageResponse<T> toResponse(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
