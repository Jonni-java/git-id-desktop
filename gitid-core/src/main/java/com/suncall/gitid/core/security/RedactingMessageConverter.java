package com.suncall.gitid.core.security;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Logback pattern converter that guarantees every formatted log message passes through SecretRedactor.
 */
public final class RedactingMessageConverter extends ClassicConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return SecretRedactor.redact(event.getFormattedMessage());
    }
}
