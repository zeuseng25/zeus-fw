# 25 — Log Alan Yönetimi (JSON log'a çıkan anahtarların izin listesi)

## Amaç

Yapılandırılmış (JSON) log'da **ayrı alan** olarak çıkan anahtarları yalnız framework belirler.
Tüketen uygulama yeni anahtar **ekleyemez**; `MDC.put("kendiAnahtarim", …)` ya da
`log.atInfo().addKeyValue(…)` yazsa da o alan JSON'a (dolayısıyla Filebeat → Graylog'a) çıkmaz.
Literatürdeki adı: *log schema governance* / *allowlist*. Engellediği şey: her uygulamanın kendi
alanını uydurması, aynı bilginin farklı adlarla indekslenmesi ve indeksteki alan patlaması
(*mapping explosion*).

## Nasıl çalışır

| Parça | Yer | Görev |
|---|---|---|
| `ZeusLogFields.HEPSI` | `zeus-base` | İzinli anahtarların **tek kaydı** |
| `ZeusLogFields` (customizer) | `zeus-base` | Spring Boot'un `StructuredLoggingJsonMembersCustomizer` uzantısı: kayıttaki anahtarları olayın MDC'sinden okuyup JSON'a ekler |
| `ZeusLogFields.VARSAYILANLAR` | `zeus-base` | İki Spring Boot ayarı (aşağıda) |
| `ZeusServletInitializer` | `zeus-base` | Ayarları WAR/WildFly'da varsayılan olarak verir |
| `CorrelationLoggingEnvironmentPostProcessor` | `zeus-logger` | Aynısını gömülü çalıştırmada verir |

Spring Boot varsayılanda MDC'deki ve key-value çiftlerindeki **her** anahtarı JSON'a yazar.
Framework bunu toptan kapatır ve yalnız kayıttakileri geri ekler:

```properties
logging.structured.json.context.include=false
logging.structured.json.customizer=com.zeus.framework.logging.ZeusLogFields
```

Customizer `spring.factories` ile değil **property** ile verilir: ince WAR'da `spring-boot`
paylaşımlı module'de olduğu için WAR'daki `spring.factories` görülmez (bkz. 18). Property yolu
WildFly 41'de doğrulandı (2026-11-25).

Bu iki ayar, uygulama `logging.structured.format.*` yazmadıkça **etkisizdir**; düz metin log'u
(konsol pattern'ı, `server.log`) değiştirmez.

## Kayıtlı alanlar

| Alan | Değeri kim doldurur | İçerik |
|---|---|---|
| `correlationId` | framework — `CorrelationIdFilter` | İsteğin uçtan uca kimliği (bkz. 18) |
| `sessionId` | framework — `RequestLoggingFilter` | HTTP oturumunun **özeti**; oturumu olmayan istekte alan çıkmaz |
| `productId` | uygulama — `spring-wildfly-arch` `ProductController` | Tek ürünle ilgili isteklerde ürün kimliği |

### `sessionId` ham oturum kimliği değildir

Ham `JSESSIONID`, ele geçirenin oturumu devralabildiği bir kimlik bilgisidir; merkezi loga
yazılmaz (OWASP Logging Cheat Sheet). Loga SHA-256 özetinin ilk 8 baytı (16 hex) yazılır: aynı
oturumun satırlarını eşlemeye yeter, geri çevrilemez. Elindeki bir çerezin log'daki karşılığı:

```bash
printf '%s' "<JSESSIONID'in noktadan önceki kısmı>" | shasum -a 256 | cut -c1-16
```

Filtre loglamak için oturum **açmaz** (`getSession(false)`). Oturum isteğin içinde açılırsa
(login) o isteğin erişim satırı alanı taşır; ondan önce atılmış satırlar taşımaz.

## Yeni alan eklemek (yalnız framework'te)

1. `ZeusLogFields`'e bir sabit + `HEPSI`'ye bir satır.
2. Değeri dolduran kod MDC'ye **o sabitle** yazar (temizlik: "Değeri kim doldurur").
3. `mvn install` → tüketen uygulamalar yeniden build edilir (zeus jar'ları WAR içinde taşınır;
   `com.zeus` module'ü ve WildFly restart'ı etkilenmez).

## Değeri kim doldurur

Anahtarın **adı** her zaman framework'ündür; **değeri** iki yoldan gelebilir:

- **Framework doldurur** (varsayılan, `correlationId` gibi): her istekte bulunan, uygulamadan
  bağımsız bilgi — bir zeus filtresi/interceptor'ı MDC'ye yazar.
- **Uygulama doldurur**: bilgiyi yalnız uygulama biliyorsa (iş alanı kimliği vb.). Anahtar yine
  önce buraya kaydedilir; uygulama yalnız değer koyar:

  ```java
  MDC.put(ZeusLogFields.PRODUCT_ID, String.valueOf(id));   // HTTP isteği içinde
  ```

  HTTP isteği içinde temizlik uygulamanın işi değildir: `RequestLoggingFilter` istek sonunda,
  erişim satırını yazdıktan sonra, kayıtlı alanların hepsini MDC'den siler. Böylece alan o
  isteğin erişim satırına da çıkar ve havuz thread'inde kalıp sonraki isteğe sızmaz.

  **İstek dışında** (zamanlanmış iş, kuyruk dinleyici) bu temizlik yoktur; orada
  `try (var a = MDC.putCloseable(ZeusLogFields.X, deger)) { … }` kullanılır.

Kural, anahtar adında uygulanır; değeri kimin yazdığı denetlenmez (bir uygulama kayıtlı bir
anahtarın değerini ezebilir — bugün `correlationId` için de böyledir).

## Uygulamanın yapacağı (Filebeat ile Graylog'a)

Yalnız log dosyasını açar; alanlarla ilgili hiçbir şey yazmaz:

```properties
logging.file.name=${jboss.server.log.dir:${java.io.tmpdir}}/<uygulama>.json
logging.structured.format.file=ecs
```

Filebeat tarafı: `filestream` input + `ndjson` parser → `output.logstash` → Graylog Beats input'u.
Çalışan ayar dosyası: [`25-filebeat.yml`](25-filebeat.yml). Graylog'da bir **Beats** input'u
(port 5044) açılır; alanlar için extractor / pipeline gerekmez. Yerelde konteyner olarak:

```bash
docker run -d --name zeus-filebeat --user root --network <graylog-agi> \
  -v "$WILDFLY_HOME/standalone/log:/logs:ro" \
  -v "$PWD/gelistirmeler/25-filebeat.yml:/usr/share/filebeat/filebeat.yml:ro" \
  docker.elastic.co/beats/filebeat:8.15.3 -e --strict.perms=false
```

İç içe ECS alanları Graylog'da `_` ile düzleşir (`log_level`, `service_name`); izinli MDC alanları
kendi adlarıyla gelir (`correlationId`).

## Bilinen sınırlar

- **Uygulama ayarı ezebilir.** İki ayar varsayılandır (en düşük öncelik). Uygulama
  `logging.structured.json.context.include=true` yazarsa kural delinir ve kayıtlı anahtarı taşıyan
  satırlar *"The name 'correlationId' has already been written"* hatasıyla **yazılamaz**.
  `logging.structured.json.*` anahtarları uygulamalarda yazılmaz; bunu yakalayan bir açılış
  denetimi yoktur.
- **Logback varsayımı.** Customizer olayı `ILoggingEvent` olarak okur (Log4j2 desteklenmez).
- **Noktalı anahtar** (`a.b`) iç içe değil düz ad olarak yazılır.

## Test

`ZeusLogFieldsTest` — framework varsayılanlarıyla Spring Boot'un gerçek ECS encoder'ından geçen
satırda kayıtlı alanın çıktığını, kayıtsız MDC ve key-value anahtarlarının çıkmadığını kilitler.
