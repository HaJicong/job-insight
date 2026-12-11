package com.jobcompass.common;

import java.util.List;

/** 分页外壳，page 从 1 开始。 */
public record PageResult<T>(List<T> items, long total, int page, int size) {
}
