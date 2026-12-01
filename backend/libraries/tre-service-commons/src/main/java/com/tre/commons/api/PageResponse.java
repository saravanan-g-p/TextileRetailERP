package com.tre.commons.api;

import java.util.List;

/**
 * Standard list response: {@code {content, page, size, totalElements, totalPages}} (architecture 08 section 9).
 * Deliberately free of Spring Data types, so services without JPA can serialise it; see {@link SpringDataPages}.
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    /** From a list query with LIMIT/OFFSET and a separate COUNT (services using JdbcClient). */
    public static <T> PageResponse<T> of(List<T> content, int page, int size, long total) {
        int pages = size == 0 ? 0 : (int) ((total + size - 1) / size);
        return new PageResponse<>(content, page, size, total, pages);
    }
}
