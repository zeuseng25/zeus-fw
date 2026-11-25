package com.zeus.framework.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.zeus.framework.correlation.CorrelationId;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

import java.util.List;
import java.util.Map;

/**
 * Yapılandırılmış (JSON) loga AYRI ALAN olarak çıkabilen anahtarların tek kaydı (izin listesi).
 *
 * <p>Spring Boot varsayılanda MDC'deki her anahtarı JSON'a yazar; o zaman log şemasını her
 * uygulama kendi {@code MDC.put}'uyla büyütür. Burada tersi geçerlidir: MDC/key-value çıktısı
 * toptan kapatılır ({@link #VARSAYILANLAR}) ve yalnız {@link #HEPSI}'deki anahtarlar geri eklenir.
 * Listede olmayan anahtar sessizce atılır. Yeni alan = bu sınıfa bir sabit + {@code HEPSI}'ye bir satır.
 *
 * <p>Değeri kim koyarsa koysun (framework filtresi ya da uygulama) yol aynıdır: MDC'ye bu
 * sınıftaki sabitle yazılır. Bkz. {@code gelistirmeler/25-log-alan-yonetimi.md}.
 */
public class ZeusLogFields implements StructuredLoggingJsonMembersCustomizer<Object> {

    /** Değeri framework doldurur ({@code CorrelationIdFilter}). */
    public static final String CORRELATION_ID = CorrelationId.MDC_KEY;

    /**
     * HTTP oturumunun ÖZETİ — ham oturum kimliği (JSESSIONID) değil. Değeri framework doldurur
     * ({@code RequestLoggingFilter}); oturumu olmayan istekte alan hiç çıkmaz.
     */
    public static final String SESSION_ID = "sessionId";

    /** Değeri UYGULAMA doldurur (spring-wildfly-arch: tek ürünle ilgili istekler). */
    public static final String PRODUCT_ID = "productId";

    /** JSON loga çıkmasına izin verilen MDC anahtarları. */
    public static final List<String> HEPSI = List.of(CORRELATION_ID, SESSION_ID, PRODUCT_ID);

    /**
     * İzin listesini devreye alan Spring Boot ayarları. {@code logging.structured.format.*}
     * yazılmadıkça etkisizdir. İnce WAR'da {@code spring.factories} görülmediği için customizer
     * property ile verilir (bkz. gelistirmeler/18-correlation-id.md).
     */
    public static final Map<String, Object> VARSAYILANLAR = Map.of(
            "logging.structured.json.context.include", "false",
            "logging.structured.json.customizer", ZeusLogFields.class.getName());

    @Override
    public void customize(JsonWriter.Members<Object> members) {
        for (String alan : HEPSI) {
            // Değer olayın kendi MDC kopyasından okunur; async appender'da da doğru kalır.
            members.add(alan, (olay) -> ((ILoggingEvent) olay).getMDCPropertyMap().get(alan)).whenNotNull();
        }
    }
}
