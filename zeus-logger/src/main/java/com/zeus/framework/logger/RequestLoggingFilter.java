package com.zeus.framework.logger;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import com.zeus.framework.logging.ZeusLogFields;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Her HTTP isteğini tek satırda loglar: metot, yol, durum kodu ve süre (ms). İstek boyunca
 * {@code sessionId} log alanını doldurur ve istek sonunda kayıtlı log alanlarını temizler
 * (bkz. gelistirmeler/25-log-alan-yonetimi.md).
 *
 * <p>Framework'ün "log atma" yeteneğinin temel parçası; uygulamalar ekstra kod yazmadan
 * istek loglarına sahip olur. {@link ZeusLoggerAutoConfiguration} tarafından kaydedilir.
 */
public class RequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        long start = System.currentTimeMillis();
        oturumAlaniniYaz(request);
        try {
            filterChain.doFilter(request, response);
        } finally {
            // Oturum bu istekte açıldıysa (login) erişim satırı da onu taşısın.
            oturumAlaniniYaz(request);
            long took = System.currentTimeMillis() - start;
            String query = request.getQueryString();
            log.info("{} {}{} -> {} ({} ms)",
                    request.getMethod(),
                    request.getRequestURI(),
                    query != null ? "?" + query : "",
                    response.getStatus(),
                    took);
            // İstek boyunca yazılan kayıtlı alanlar (uygulamanın koydukları dahil) burada
            // temizlenir; yoksa havuz thread'inde kalıp sonraki isteğin loglarına sızar.
            // correlationId'yi dışarıdaki CorrelationIdFilter temizler.
            for (String alan : ZeusLogFields.HEPSI) {
                if (!alan.equals(ZeusLogFields.CORRELATION_ID)) {
                    MDC.remove(alan);
                }
            }
        }
    }

    private static void oturumAlaniniYaz(HttpServletRequest request) {
        HttpSession session = request.getSession(false); // false: loglamak için oturum AÇILMAZ
        if (session != null) {
            MDC.put(ZeusLogFields.SESSION_ID, oturumOzeti(session.getId()));
        }
    }

    /**
     * Ham oturum kimliği, ele geçirenin oturumu devralabildiği bir kimlik bilgisidir; loga
     * yazılmaz. Yerine SHA-256 özetinin ilk 8 baytı (16 hex) yazılır: aynı oturumun satırlarını
     * eşlemeye yeter, geri çevrilemez.
     */
    static String oturumOzeti(String sessionId) {
        try {
            byte[] ozet = MessageDigest.getInstance("SHA-256").digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(ozet, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // SHA-256 her JVM'de zorunludur
        }
    }
}
