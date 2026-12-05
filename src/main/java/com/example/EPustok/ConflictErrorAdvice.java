package com.example.EPustok;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

/**
 * A write that loses a race (a constraint, an optimistic lock or a database lock) is a 409 shown by the error page,
 * not a server error. Controllers that can explain the failure still catch it themselves.
 */
@ControllerAdvice(basePackages = {
        "com.example.EPustok.cart", "com.example.EPustok.market",
        "com.example.EPustok.order", "com.example.EPustok.payment"})
public class ConflictErrorAdvice {
    private static final Logger log = LoggerFactory.getLogger(ConflictErrorAdvice.class);

    @ExceptionHandler({DataIntegrityViolationException.class, ConcurrencyFailureException.class})
    public void conflict(Exception e, HttpServletResponse response) throws IOException {
        log.warn("Request lost a data conflict", e);
        response.sendError(HttpStatus.CONFLICT.value());
    }
}
