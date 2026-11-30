# 26 — MCP entegrasyon rehberi (uygulama geliştiricisi için adım adım)

Bu doküman, zeus-fw'yi tüketen bir uygulamanın (örnek: `../spring-wildfly-arch`) bir servis
metodunu `zeus-ai-mcp` ile harici AI ajanlarına nasıl açacağını **yapılacaklar sırasıyla** anlatır.
Modülün tasarımı, gerekçeleri ve güvenlik kararları burada tekrarlanmaz — onlar için
`23-zeus-ai-mcp.md`.

Özet: altı adım — bağımlılık, property'ler, `@Tool` metodu, yayın kaydı, test kilidi, deploy.

## Ön koşul (platform tarafı, bir kez)

MCP'nin 3. parti jar'ları WAR'a girmez, paylaşımlı `com.zeus` module'ünden gelir. Module'de yoksa
platform ekibi kurar ve WildFly'ı yeniden başlatır:

```bash
cd zeus-fw
mvn clean install
./scripts/install-zeus-module.sh     # main slot güncellendiyse WildFly RESTART
```

Build için `JAVA_HOME` **JDK 25**'i göstermelidir; JDK 17 ile derleme
`release version 25 not supported` hatasıyla düşer.

## 1. Bağımlılığı ekle

`pom.xml` — sürüm yazılmaz (BOM yönetir):

```xml
<dependency>
    <groupId>com.zeus</groupId>
    <artifactId>zeus-ai-mcp</artifactId>
</dependency>
```

## 2. Property'leri yaz

`src/main/resources/application.properties`:

```properties
# MCP için LLM GEREKMEZ. Uygulama kendi LLM çağrısını yapmıyorsa false yazın (aşağıya bakın).
zeus.ai.enabled=false
zeus.ai.mcp.enabled=true
zeus.ai.mcp.token=${ZEUS_MCP_TOKEN:}
spring.ai.mcp.server.protocol=STREAMABLE
spring.ai.mcp.server.streamable-http.mcp-endpoint=/api/mcp
spring.ai.mcp.server.name=uygulama-adi
spring.ai.mcp.server.version=0.0.1
```

- **`protocol=STREAMABLE` mutlaka yazılır.** Yazılmazsa Spring AI eski SSE taşımasını yayınlar ve
  token filtresi onu korumaz.
- **Token repoya yazılmaz** (aşağıdaki bölüm). Boşsa uygulama açılmaz.
- **Aynı satırlar `src/test/resources/application.properties`'e de yazılır**; test dosyası main'i
  gölgeler. Orada token için sabit bir test değeri yeterlidir (`zeus.ai.mcp.token=test-mcp-token`).

### `zeus.ai.enabled`: `false` mı `true` mu

Bu satır **yazılmak zorundadır** (`zeus-ai-mcp`, `zeus-ai`'ye bağımlıdır; satır hiç yoksa
`ZeusCapabilityVerifier` açılışı düşürür). Değeri uygulamaya göre seçilir:

| Uygulama | Değer | Sonuç |
|---|---|---|
| Yalnız MCP tool'u yayınlıyor, kendi LLM çağrısı yok | `false` | LLM istemcisi kurulmaz; API anahtarı, model adresi **gerekmez** |
| `ZeusAiAssistant` / `ZeusAgent` de kullanıyor (örnek: `spring-wildfly-arch`) | `true` | Spring AI OpenAI-uyumlu istemciyi kurar; `spring.ai.openai.api-key` **boş olamaz** |

MCP tool çağrısı LLM'e gitmez: modeli çalıştıran taraf dışarıdaki ajandır, uygulama yalnız veriyi
verir. `true` yazıp anahtar vermemek açılışı şu hatayla düşürür:

```
Error creating bean with name 'openAiChatModel' ... At least one credential source must be
specified: credential (apiKey), workloadIdentity, or adminApiKey
```

**Ölçüm (2026-11-30, WildFly 41 + Oracle) — "yalnız MCP" modu uçtan uca çalışıyor.**
`spring-wildfly-arch` geçici olarak LLM kullanan sınıfları çıkarılıp `zeus.ai.enabled=false`,
`zeus.ai.agent.enabled=false` ve **boş** `spring.ai.openai.api-key` ile deploy edildi:
deploy başarılı, açılış logunda `openAiChatModel` hiç kurulmadı ve ERROR satırı yok, MCP ucu
3 tool yayınladı, `test-mcp-uctan-uca.sh` 13/13, Claude Code `searchProducts` ve
`findProductById`'yi çağırıp doğru veri aldı. (Değişiklik geri alındı; repoda kalmadı.)

`false` yazıldığında uygulamada `ZeusAiAssistant` / `ZeusAgent` enjekte eden bir sınıf
**kalmamalıdır** — o bean'ler kurulmaz ve açılış "bean bulunamadı" hatasıyla düşer.

`true` gerekiyorsa `spring.ai.openai.base-url`, `spring.ai.openai.api-key` ve
`spring.ai.openai.chat.model` da yazılır (bkz. `15-zeus-ai.md`).

### MCP token nedir

`zeus.ai.mcp.token`, MCP ucunu koruyan **paylaşılan sırdır**: sunucunun bildiği tek bir gizli
metin. Ajan her isteğinde bu değeri `X-Zeus-Mcp-Token` header'ında gönderir; framework'ün filtresi
(`ZeusMcpTokenFilter`) eşleşmeyen ya da header'sız isteği `401` ile reddeder.

`${ZEUS_MCP_TOKEN:}` yazımı Spring'in yer tutucusudur: "değeri `ZEUS_MCP_TOKEN` ortam
değişkeninden al; tanımlı değilse boş bırak". Boş kalırsa uygulama **açılmaz** (fail-closed) —
korumasız bir uç yayına girmesin diye.

| Soru | Cevap |
|---|---|
| Değeri kim üretir? | Ortamı işleten ekip. Rastgele ve uzun olmalı: `openssl rand -hex 24` |
| Nerede durur? | WildFly sürecinin ortam değişkeninde (ya da kurumun sır yöneticisinde). Repoda, property dosyasında, logda **durmaz** |
| WildFly'a nasıl verilir? | `export ZEUS_MCP_TOKEN=...` yapılmış kabuktan `standalone.sh` başlatılır (servis olarak koşuyorsa servis tanımının ortamına yazılır) |
| Ajana nasıl verilir? | Ajanın MCP sunucu tanımına header olarak: `X-Zeus-Mcp-Token: <değer>` |
| Nasıl değiştirilir? | Ortam değişkenini değiştir + WildFly'ı yeniden başlat + ajanların tanımını güncelle |
| Header adı değişir mi? | `zeus.ai.mcp.token-header` ile (varsayılan `X-Zeus-Mcp-Token`) |

**Sınırı:** bu bir kimlik değildir. Sırrı bilen herkes aynı yetkiye sahiptir; kimin çağırdığı
ayırt edilmez, tool bazlı yetki yoktur, tek kişinin erişimi iptal edilemez (yalnız sır döndürülür).
Bu yüzden yayınlanan yüzey salt okunur tutulur. Gerçek kimlik gelecek `zeus-security` modülünün
işidir (bkz. `23-zeus-ai-mcp.md` → "Bilinen boşluk").

## 3. Servis metodunu `@Tool` olarak yaz

Yeni anotasyon yoktur; Spring AI'ın `@Tool` / `@ToolParam`'ı kullanılır. Örnek
(`spring-wildfly-arch`, `ai/ProductAiTools`):

```java
@Tool(description = "Adında verilen metin geçen ürünleri arar (büyük/küçük harf duyarsız, "
        + "kısmi eşleşme); id, ad, fiyat ve stok döner. Eşleşme yoksa boş liste döner.")
public List<ProductResponse> searchProducts(
        @ToolParam(description = "Ürün adında aranacak metin, ör. 'lap'") String name) {
    return productService.searchByName(name);
}
```

- Açıklamalar yorum değil, dışarıya yayınlanan **sözleşmedir**: ajan tool'u ve parametreyi bu
  metinle seçer.
- Dışarıya entity değil DTO döner.
- Yeni veri erişimi gerekiyorsa uygulamanın kendi kuralı aynen geçerlidir (örnek uygulamada:
  önce stored procedure, sonra repository arayüzü + impl'leri, sonra servis). MCP yeni bir veri
  yolu açmaz.
- **Yalnız okuma yapan metot açılır.** Yazma yapan bir tool açılacaksa yetki kontrolü metodun
  içinde olmalıdır.

## 4. Yayın yüzeyine kaydet

`@Tool` yazmak metodu dışarı açmaz; açan şey uygulamanın kayıt bean'idir:

```java
@Configuration
public class McpConfig {
    @Bean
    ZeusMcpTools zeusMcpTools(ProductAiTools productAiTools) {
        return ZeusMcpTools.of(productAiTools);
    }
}
```

Mevcut bir tool sınıfına metot eklendiyse bu dosyaya dokunulmaz. Yeni bir tool sınıfı yazıldıysa
`of(...)` listesine eklenir. "Bu uygulama dışarı ne açıyor?" sorusunun cevabı bu tek dosyadır.

## 5. Test kilidini güncelle

Uygulamada yayınlanan tool adlarını sabitleyen bir test bulunmalıdır (örnek: `McpConfigTest`,
`ToolCallbackProvider`'dan adları okuyup beklenen listeyle karşılaştırır). Yeni tool eklendiğinde
beklenen liste elle güncellenmezse build kırılır — amaç, bir tool'un sessizce yayına girmesini
engellemektir.

## 6. Deploy et ve doğrula

```bash
export ZEUS_MCP_TOKEN=$(openssl rand -hex 24)     # WildFly bu ortamla başlamalı
./scripts/deploy.sh --start                       # uygulama reposunda
../zeus-fw/scripts/test-mcp-uctan-uca.sh          # gerçek protokolle 13 iddia
```

Guard şunları ölçer: token'sız/yanlış token'lı istek `401`, `/sse` `404`, `tools/list`,
`tools/call`, audit satırı ve correlation-id.

Claude Code ile denemek için:

```bash
claude mcp add --transport http --scope local zeus-arch \
  http://127.0.0.1:8080/spring-wildfly-arch/api/mcp \
  --header "X-Zeus-Mcp-Token: $ZEUS_MCP_TOKEN"
claude mcp list        # ✔ Connected beklenir
```

Yerelde `localhost` yerine `127.0.0.1` kullanın: WildFly yalnız IPv4 loopback'i dinler ve
`localhost` başka bir sürece (ör. 8080'i tutan bir container) gidebilir.

**Ölçüm (2026-11-30, WildFly 41 + Oracle):** guard 13/13; Claude Code bağlandı ve
`listProducts`, `findProductById`, `searchProducts` tool'larını çağırıp doğru veri aldı; her çağrı
sunucu logunda `ZeusMcpAuditor` satırıyla göründü.

## Curl ile elle test (örnek: `spring-wildfly-arch`)

MCP, JSON-RPC'yi HTTP `POST` ile taşır. Elle test dört istektir: oturum aç → "hazırım" bildir →
tool'ları listele → tool çağır. Aşağıdaki komutlar bu sırayla, aynı kabukta çalıştırılır
(2026-11-30'da WildFly 41 üzerinde aynen koşturuldu; çıktılar o koşudandır).

```bash
export ZEUS_MCP_TOKEN=<WildFly'ın bildiği sır>
URL=http://127.0.0.1:8080/spring-wildfly-arch/api/mcp
```

**0) Koruma çalışıyor mu** — token'sız istek `401` dönmeli:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$URL" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
# 401
```

**1) Oturum aç (`initialize`)** — yanıtın `Mcp-Session-Id` header'ı sonraki isteklerde gerekir:

```bash
SID=$(curl -s -D - -o /dev/null -X POST "$URL" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -H "X-Zeus-Mcp-Token: $ZEUS_MCP_TOKEN" \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}' \
  | grep -i '^mcp-session-id:' | awk '{print $2}' | tr -d '\r')
echo "$SID"      # 36 karakterlik bir kimlik; boşsa token ya da URL yanlıştır
```

**2) "Hazırım" bildirimi** — `202` döner, gövdesi yoktur:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -X POST "$URL" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -H "X-Zeus-Mcp-Token: $ZEUS_MCP_TOKEN" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","method":"notifications/initialized"}'
# 202
```

**3) Tool'ları listele (`tools/list`)**:

```bash
curl -s -X POST "$URL" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -H "X-Zeus-Mcp-Token: $ZEUS_MCP_TOKEN" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list"}'
```

Yanıt SSE biçimindedir; asıl JSON `data:` satırındadır (kısaltılmış):

```
event:message
data:{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"findProductById","description":"Verilen id'ye sahip ürünü döner; ürün yoksa null döner.","inputSchema":{...,"properties":{"id":{"type":"integer","description":"Ürünün sayısal id'si"}},"required":["id"]}},{"name":"listProducts",...},{"name":"searchProducts",...}]}}
```

**4) Tool çağır (`tools/call`)** — `searchProducts`, adında "key" geçen ürünler:

```bash
curl -s -X POST "$URL" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -H "X-Zeus-Mcp-Token: $ZEUS_MCP_TOKEN" -H "Mcp-Session-Id: $SID" \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"searchProducts","arguments":{"name":"key"}}}'
```

```
event:message
data:{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"[{\"id\":3,\"name\":\"Keyboard\",\"price\":750,\"stock\":50}]"}],"isError":false}}
```

Diğer tool'lar için yalnız `params` değişir:

```
{"name":"listProducts","arguments":{}}
{"name":"findProductById","arguments":{"id":1}}
```

**Sunucu tarafında doğrulama** — her `tools/call` bir audit satırı bırakır:

```bash
grep ZeusMcpAuditor $WILDFLY_HOME/standalone/log/server.log | tail -1
# ... MCP tool çağrıldı — araç=searchProducts, süre=4 ms, sonuç=BASARILI, thread=default task-4
```

| Elle testte görülen | Anlamı |
|---|---|
| `401` + `application/problem+json` | Token header'ı yok ya da değeri yanlış (ikisi aynı yanıtı alır) |
| `"Session ID missing"` | 1. adım atlanmış ya da `Mcp-Session-Id` header'ı gönderilmemiş |
| `$SID` boş | `initialize` reddedildi — token/URL'yi kontrol edin; `localhost` yerine `127.0.0.1` kullanın |
| `"isError":true` | İstek ulaştı, tool metodu hata fırlattı; ayrıntı audit satırında ve server.log'da |

Aynı ölçümün otomatik hâli `scripts/test-mcp-uctan-uca.sh`'tır (13 iddia).

## Geliştiricinin yazmadığı şeyler

Token filtresi, her çağrının audit logu, correlation-id taşınması ve hata dönüşümü framework'ten
gelir; uygulamada bunlar için kod yoktur.

## Sık yapılan hatalar

| Belirti | Sebep |
|---|---|
| Uygulama açılışta düşüyor | Token boş, `protocol` yazılmamış ya da `STREAMABLE` dışında bir değer |
| Açılış düşüyor: `openAiChatModel ... At least one credential source must be specified` | `zeus.ai.enabled=true` ama `spring.ai.openai.api-key` boş. Yalnız MCP kullanılıyorsa `false` yapın |
| Deploy düşüyor: `NoSuchMethodException ...HttpServlet...Transport...<init>()` | WAR'da framework'ün `metadata-complete="true"` taşıyan `WEB-INF/web.xml`'i yok — WAR Maven ile değil IDE artefaktıyla üretilmiş ya da `zeus-war-defaults` eski. `mvn clean package` ile üretin |
| Açılış düşüyor, "yetenek bildirilmemiş" | Jar pom'da var ama `zeus.ai.mcp.enabled` yazılmamış |
| Korumasız `/mcp` ucu yayında | Property `true` ama `zeus-ai-mcp` pom'da yok; yalnız build guard'ı `test-mcp-opt-in-butunlugu.sh` yakalar |
| Tool `tools/list`'te görünmüyor | Sınıf `ZeusMcpTools.of(...)`'a eklenmemiş |
| Ajan `401` alıyor | Header adı/değeri yanlış ya da WildFly başka bir `ZEUS_MCP_TOKEN` ile yeniden başlamış |
| Testler context yüklerken düşüyor | MCP property'leri `src/test/resources/application.properties`'e yazılmamış |
