package org.example.tempproxyapi.domain;

public enum ErrorCode {
    VALIDATION_ERROR,
    UPSTREAM_ERROR,
    UPSTREAM_TIMEOUT,
    RATE_LIMIT_EXCEEDED,
    INTERNAL_ERROR
}
