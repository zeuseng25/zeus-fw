package com.zeus.framework.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.slf4j.event.KeyValuePair;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Framework varsayılanlarıyla ({@link ZeusLogFields#VARSAYILANLAR}) üretilen gerçek ECS satırında
 * yalnız kayıtlı alanların çıktığını kilitler — Spring Boot'un kendi encoder'ı üzerinden.
 */
class ZeusLogFieldsTest {

    @Test
    void yalnizKayitliAlanlarJsonaYazilir() {
        MockEnvironment environment = new MockEnvironment();
        ZeusLogFields.VARSAYILANLAR.forEach((ad, deger) -> environment.setProperty(ad, deger.toString()));
        LoggerContext context = new LoggerContext();
        context.putObject(Environment.class.getName(), environment);
        StructuredLogEncoder encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat("ecs");
        encoder.start();

        LoggingEvent event = new LoggingEvent();
        event.setLevel(Level.INFO);
        event.setLoggerName("test");
        event.setThreadName("t1");
        event.setMessage("merhaba");
        event.setInstant(Instant.now());
        event.setMDCPropertyMap(Map.of(ZeusLogFields.CORRELATION_ID, "abc-123", "uygulamaninAnahtari", "x"));
        event.setKeyValuePairs(List.of(new KeyValuePair("uygulamaninKvAnahtari", "y")));

        String json = new String(encoder.encode(event), StandardCharsets.UTF_8);

        assertThat(json)
                .contains("\"correlationId\":\"abc-123\"")
                .contains("\"message\":\"merhaba\"")
                .doesNotContain("uygulamaninAnahtari")
                .doesNotContain("uygulamaninKvAnahtari");
    }
}
