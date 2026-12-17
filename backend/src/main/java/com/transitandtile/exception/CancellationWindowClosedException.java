package com.transitandtile.exception;

public class CancellationWindowClosedException extends RuntimeException {
    public CancellationWindowClosedException() {
        super("The 24-hour cancellation deadline has passed. Your reservation is still confirmed.");
    }
}
