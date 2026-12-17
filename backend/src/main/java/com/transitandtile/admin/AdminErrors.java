package com.transitandtile.admin;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class AdminErrors {
    private AdminErrors() {}
    static ResponseStatusException missing(String name) { return new ResponseStatusException(HttpStatus.NOT_FOUND,name+" not found."); }
    static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
    static ResponseStatusException stale() { return conflict("This record changed. Reload it and review the new version before retrying."); }
}
