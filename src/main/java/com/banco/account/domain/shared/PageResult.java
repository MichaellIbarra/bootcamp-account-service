package com.banco.account.domain.shared;

import java.util.List;

public record PageResult<T>(List<T> content, int page, int size, long totalElements) {
    public PageResult {
        content = content == null ? List.of() : List.copyOf(content);
    }

    public int totalPages() {
        return size == 0 ? 0 : (int) ((totalElements + size - 1) / size);
    }
}
