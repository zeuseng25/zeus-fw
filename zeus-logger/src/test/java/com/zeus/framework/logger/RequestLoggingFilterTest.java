package com.zeus.framework.logger;

import com.zeus.framework.logging.ZeusLogFields;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    @AfterEach
    void temizle() {
        MDC.clear();
    }

    @Test
    void oturumVarsaOzetiYazilirHamKimlikYazilmaz() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String hamKimlik = request.getSession(true).getId();
        AtomicReference<String> zincirdeGorulen = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> zincirdeGorulen.set(MDC.get(ZeusLogFields.SESSION_ID)));

        assertThat(zincirdeGorulen.get()).matches("[0-9a-f]{16}").isNotEqualTo(hamKimlik)
                .isEqualTo(RequestLoggingFilter.oturumOzeti(hamKimlik));
    }

    @Test
    void oturumYoksaAlanYazilmazVeOturumAcilmaz() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        AtomicReference<String> zincirdeGorulen = new AtomicReference<>("dolu");

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> zincirdeGorulen.set(MDC.get(ZeusLogFields.SESSION_ID)));

        assertThat(zincirdeGorulen.get()).isNull();
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void istekSonundaKayitliAlanlarTemizlenirCorrelationIdKalir() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession(true);
        MDC.put(ZeusLogFields.CORRELATION_ID, "abc");

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> MDC.put(ZeusLogFields.PRODUCT_ID, "42")); // uygulamanın koyduğu değer

        assertThat(MDC.get(ZeusLogFields.SESSION_ID)).isNull();
        assertThat(MDC.get(ZeusLogFields.PRODUCT_ID)).isNull();
        assertThat(MDC.get(ZeusLogFields.CORRELATION_ID)).isEqualTo("abc");
    }
}
