# Web Plus

Web Plus 是面向 Spring Boot 4 / WebFlux 的企业级 Web 增强框架骨架，用于从业务系统中沉淀通用 Web、认证上下文、接口保护、日志、文档、Excel、MQ、任务等基础能力。

## 模块结构

| 模块 | 职责 |
| --- | --- |
| `web-plus-core` | 通用模型、常量、基础 SPI、响应结构、Reactor/异步上下文传播和工具 |
| `web-plus-resilience` | 出站同步调用与 Flux 的并发隔离、计数熔断与拒绝原因 |
| `web-plus-error` | 统一异常、错误码、全局异常处理和错误码文档贡献 |
| web-plus-web | WebFlux、HTTP 客户端、当前用户桥接和接口加密 |
| `web-plus-security` | 当前用户上下文、认证过滤器、鉴权注解、安全自动配置、请求参数令牌解析 |
| `web-plus-license` | 标准签名许可证签发与校验，不依赖 Spring |
| `web-plus-license-starter` | 按需引入的离线授权、在线短期租约、启动及 WebFlux 请求校验 |
| `web-plus-protection` | 防重复提交、服务侧限流、防刷等接口保护能力 |
| `web-plus-log` | HTTP TraceId、WebClient 透传、访问日志、操作日志、登录日志、数据变更桥接和日志 SPI |
| `web-plus-doc` | SpringDoc / OpenAPI 文档增强 |
| `web-plus-excel` | FastExcel 导入导出基础设施 |
| `web-plus-dict` | 基于 Redis Plus 三级缓存的字典翻译与刷新，ClassValue 仅按视图类型复用字段绑定 |
| `web-plus-mq` | Spring Cloud Stream 消息、Observation 与消费线程 TraceId 恢复能力 |
| `web-plus-job` | PowerJob Worker 公共处理器 |
| web-plus-starter | WebFlux 与安全的最小入口 |
| web-plus-entity | 持久化实体与字段注解 |
| web-plus-jpa | Controller、Service、Repository、审计及数据权限 |
| web-plus-full-starter | 包含通用扩展和接口保护的完整入口 |

## 接入选择

最小入口只包含核心、错误、WebFlux 和安全模块。身份透传需要配置可信令牌。
需要防重和限流时显式引入 web-plus-protection。需要 JPA 实体基类时选择 web-plus-entity，
通用增删改查和数据权限使用 web-plus-jpa。完整入口包含这些扩展以及日志、字典、文档、
Excel、消息与任务。软件许可单独接入。字典依赖缓存与锁，队列、幂等和限流独立选择。

ExternalHttpClient.getText 返回 Mono，调用方应组合响应链并传递取消。
ExcelSupport.exportChunks 直接将工作簿分块写入响应。响应消费者负责释放接收的缓冲区。

## 出站调用与投递

只需要渠道路由和重试时间计算时引入 `web-plus-core`。实现 `DeliveryChannel<T>`，
将实例集合传给 `ChannelRegistry<T>`。注册表按原始标识精确匹配，拒绝空白、首尾空白和重复标识。
调用方在失败后决定是否重试，负责事务、幂等、存储与调度。同一事件重复投递时保持事件编号不变。

```java
var channels = new ChannelRegistry<String>(configuredChannels);
channels.require(channelId).deliver(eventId, payload);
```

`new RetryPolicy(4, Duration.ofSeconds(1), Duration.ofSeconds(3))` 表示总共允许四次尝试。
从第一次失败开始调用 `nextDelay(failedAttempts)`，依次得到 1、2、3 秒，第四次失败得到空值。

需要出站保护时单独引入 `web-plus-resilience`。它只对外暴露 Reactor 与自己的保护接口。
按目标在应用装配阶段创建并复用实例，参数按目标容量和可接受失败率配置。
不同目标使用独立的实例。每个实例在单个 JVM 内共享许可和窗口，不能代替全局限流。

```java
var guard = new CallGuard("catalog", 8, 50, 20, 50.0f, Duration.ofSeconds(30));
var value = guard.execute(client::load);
var events = guard.stream(() -> client.events().timeout(Duration.ofSeconds(10)));
```

并发满载立即拒绝。每次订阅在取得许可后才创建上游，许可持续到流完成、失败或取消。
部分数据后出错只记录一次失败。取消和拒绝不参与失败率计算。熔断期结束后只放行一次探测，
探测取消后可重新尝试。调用方通过 `CallRejectedException.reason()` 区分 `CONCURRENCY_LIMIT`
和 `CIRCUIT_OPEN`。保护器不切换线程、不自动重试。希望将上游超时计为失败时，把超时设置在
传入的流内。使用外部超时时，保护器收到的是取消信号。

## 扩展契约

- 外部 HTTP 调用通过 ExternalHttpClientCustomizer 配置独立的 WebClient.Builder。
  注册多个 Bean 时使用 Spring 的 Order 指定顺序，可单独挂载链路追踪、超时策略或连接器。
  对具有副作用的请求不默认重试。
- 权限注解通过 CurrentUserProvider 获取调用身份，交给 PermissionResolver 执行权限及角色判断。
  响应式方法在订阅时先鉴权，再进入业务方法，重复订阅会重新校验。
- 业务自定义导出样式时声明 ExcelStyleStrategyFactory Bean，构造参数传入场景和策略的映射，
  例如 Map.of(ExcelStyleType.PRINT, printStyle)。未指定的样式使用内置策略。
  每次导出独立创建有状态的 WriteHandler，避免跨工作簿共享行列信息。

## 设计原则

- 普通模块只暴露 API、注解、SPI 和可复用基础类型。
- 自动装配、过滤器、切面和运行时实现放入 starter 或各能力模块的自动配置中。
- 业务系统按需引入单能力模块；通用能力由 `web-plus-starter` 聚合。需要软件授权时额外引入
  `web-plus-license-starter`，按 [授权接入说明](web-plus-license-starter/README.md) 选择在线或离线模式。
- Web Plus 按 Maven Central 独立制品消费，消费方项目不要通过本地源码目录引入。
- 不把任何业务系统的私有语义、表结构、租户规则或具体服务调用写进 Web Plus。

基础服务通过 `ResponseTranslator` 组合响应转换策略，按 `order()` 顺序传递每一步的返回值。
转换器可以返回新对象与不可变列表；分页结果保留仓库提供的总数、页码、页大小和总页数。

## 类型化树

`web-plus-core` 提供 `Identifiable<ID>` 身份契约，以及 `ParentAware<ID>`、`TreeNode<ID, N>`
和 `TreeAssembler`。普通 DTO 可通过 ID、父级 ID 与子节点写入方法引用装配，树节点也可直接使用
`TreeAssembler.assemble(nodes, rootParent, comparator)`。装配会拒绝空或重复 ID 及父级环，并在全部
校验通过后才写入子节点；父级不在输入集合中的孤儿节点不会被提升为根节点。

## 获取依赖

### 环境要求

| 要求 | 最低版本 |
| --- | --- |
| JDK | Oracle GraalVM 25（最新 GA 修复版） |
| Spring Boot | 4.2.0+ |
| Gradle | 9.9.4+ |

### 推荐方式：Starter

```kotlin
dependencies {
    implementation("io.github.guanxiangkai:web-plus-starter:<version>")
}
```

### 按需引入

```kotlin
dependencies {
    implementation("io.github.guanxiangkai:web-plus-resilience:<version>")
    implementation("io.github.guanxiangkai:web-plus-core:<version>")
    implementation("io.github.guanxiangkai:web-plus-security:<version>")
    implementation("io.github.guanxiangkai:web-plus-log:<version>")
}
```

### Version Catalog

```toml
[versions]
web-plus = "<version>"

[libraries]
web-plus-starter = { group = "io.github.guanxiangkai", name = "web-plus-starter", version.ref = "web-plus" }
web-plus-web = { group = "io.github.guanxiangkai", name = "web-plus-web", version.ref = "web-plus" }
web-plus-security = { group = "io.github.guanxiangkai", name = "web-plus-security", version.ref = "web-plus" }
web-plus-log = { group = "io.github.guanxiangkai", name = "web-plus-log", version.ref = "web-plus" }
```

## 构建

```bash
./gradlew build
```

基础配置示例见 `application-example.yml`。

## 全链路追踪

`web-plus-log` 默认从 Micrometer Tracing 当前 Span 获取标准 TraceId，并将同一个值写入
`X-Trace-Id` 请求头、响应头、Reactor Context 和 MDC。通过 Spring Boot 自动配置
`WebClient.Builder` 创建的客户端会同时获得标准 W3C `traceparent` 和 `X-Trace-Id` 透传；
不要使用 `WebClient.create()` 绕过自动配置构建器。

`web-plus-core` 使用 Micrometer Context Propagation 统一覆盖 Reactor 调度器和默认虚拟线程
执行器。自定义线程池应注入名为 `webPlusContextTaskDecorator` 的 `TaskDecorator`。
`web-plus-mq` 在消息头写入 `X-Trace-Id`，并在函数式消费者执行前恢复、执行后清理上下文。

业务应用需要标准 Span、W3C 传播和可视化后端时，应引入与项目 Spring Boot 版本一致的
`spring-boot-starter-opentelemetry`。OTLP 导出地址、采样率和启用开关属于部署配置，
不得硬编码在公共框架中。

## 密码输入与编码

接口继续使用 `password`、`oldPassword` 和 `newPassword` 字段；字段名称不决定密码值的处理方式。
已约定客户端提交 SHA-1 小写十六进制摘要的应用，可显式注册
`io.github.guanxiangkai.web.plus.security.password.ProtocolPasswordEncoder`，并通过
`PasswordProtocol.PASSWORD_PATTERN` 与 `PasswordProtocol.requirePassword` 校验输入。
实际存储和匹配委托 Spring Security BCrypt，不执行二次摘要，不增加存储格式前缀。

此能力不自动启用，也不改变默认 `BCryptPasswordEncoder`。使用原始密码的应用维持自身协议，
不能仅根据字段名称或现有 BCrypt 格式判断其输入类型。摘要属于密码等效凭据，仍须使用 HTTPS，
密码字段应标记为只写并从日志中排除；本能力不执行存量账号迁移或密码重置。

## 客户端 IP 恢复

`web-plus-core` 默认只使用 TCP 连接对端地址，绝不因地址位于内网自动信任
`X-Forwarded-For`。部署在受控反向代理之后时，必须显式配置全部可信代理 IP 或 CIDR：

```yaml
server:
  forward-headers-strategy: none
web-plus:
  client-ip:
    trusted-proxies:
      - 192.0.2.10
      - 198.51.100.0/28
      - 2001:db8::10
```

示例地址需替换为实际受控代理。入口代理必须清理外部伪造转发头，再追加真实对端；
本解析器需要未经提前改写的远端地址，因此使用上述 SPI 时关闭服务器自动转发头转换。

默认解析器从 `X-Forwarded-For` 的右侧开始剥离可信代理；TCP peer、转发链中的任意地址必须是
IP 字面量。缺少 peer 或转发链、以及 `unknown`、主机名、空值和非法字面量都会回退为 TCP peer
（没有 peer 时为 `unknown`）。应用如有自己的网络信任边界，可注册 `ClientIpResolver` Bean 覆盖
默认解析器。`IpUtils.getClientIp(...)` 仅返回 TCP peer；需要转发恢复的调用方应注入该 SPI。
手工构造 `AccessLogFilter`、`LoginLogAspect`、`OperationLogAspect` 和 `DebounceFilter` 时，
必须提供 `ClientIpResolver`。这些默认行为及构造器契约由 Web Core 4、Log/Protection 3、Web 7
和聚合 Starter 8 的主版本表达；网关后部署必须先完成可信代理配置再接入。

网关认证的 `gatewayTrustedIps` 与 `gatewayTrustedProxyIps` 是独立的服务身份授权配置，不能用
客户端 IP 恢复配置替代。

## 受限租户转发

`web-plus-security` 提供显式创建的 `TenantForwardingExchangeFilterFunction`。它只向构造时指定的
精确 Origin（scheme、host、有效端口）发送 `X-Tenant-Id`；不匹配的请求会先移除已有租户头，且不读取
当前用户。匹配请求保留非空显式租户头，否则在订阅时通过 `CurrentUserProvider#getCurrentUserMono()`
读取当前租户。过滤器不透传认证令牌，也不会自动注册到全局 `WebClient.Builder`。
租户头必须为单值且不能包含 HTTP 控制字符；显式跨租户调用的业务授权由调用方负责。

```java
HttpClient httpClient = HttpClient.create().followRedirect(false);
WebClient tenantClient = WebClient.builder()
        .clientConnector(new ReactorClientHttpConnector(httpClient))
        .filter(new TenantForwardingExchangeFilterFunction(currentUserProvider,
                List.of(URI.create("https://orders.example.test"))))
        .build();
```

允许 Origin 必须不含 userinfo、路径、查询参数和片段，例如 `https://orders.example.test`；默认端口会按
HTTP 80、HTTPS 443 规范化。传输层重定向不会再次经过 `ExchangeFilterFunction`，因此使用该过滤器时必须
关闭自动重定向；上例仅说明 Reactor Netty 的配置，不代表其他连接器也已覆盖。

## 请求参数令牌

`web-plus-security` 提供 `RequestParameterTokenResolver`，供认证过滤器或网关适配器显式解析
URL 查询参数和 JSON 请求体中的 `token`。查询参数优先；解析到的查询参数会从下游 URL 移除。
当 query 与 body 同时提供时认证仍采用 query，且 body 中的 `token` 同样会从下游 JSON 中移除。
未找到令牌或 JSON 不合法时则原样重放请求体。解析器默认最多缓存 1 MiB 请求体，不读取
multipart、SSE、NDJSON 或流式 JSON 请求。

```java
RequestParameterTokenResolver resolver = new RequestParameterTokenResolver(objectMapper);

return resolver.resolve(exchange).flatMap(resolution -> {
    // 令牌可能为空；下游必须使用 resolution.exchange()，而不是原 exchange。
    return continueAuthentication(resolution.token(), resolution.source(), resolution.exchange());
});
```

对于超出缓存上限、重复参数、空白/含空白/超长令牌，以及非字符串 JSON `token`，解析器会拒绝请求，
且异常消息不会包含令牌值。

## 接口加密

`web-plus-web` 内置 WebFlux 过滤器，可对标注了 `@ApiCrypto` 的接口执行 JSON 入参解密和 JSON 出参加密。未标注 `@ApiCrypto` 的接口保持普通明文接口行为。总开关默认关闭；启用后默认策略为 `SM4_CBC_SM3_V1`，请求和响应 keyId 分别为 `request-default`、`response-default`，应用应显式配置实际密钥与密钥标识。

```yaml
web-plus:
  api-crypto:
    enabled: false
    strategy: SM4_CBC_SM3_V1
    pbkdf2-iterations: 120000
    request:
      enabled: true
      key-id: request-default
      key: ${WEB_PLUS_API_REQUEST_CRYPTO_KEY:}
    response:
      enabled: true
      key-id: response-default
      key: ${WEB_PLUS_API_RESPONSE_CRYPTO_KEY:}
    runtime:
      max-request-body-size: 4MB
      max-response-body-size: 8MB
      max-query-envelope-length: 16384
      worker-count: 8
      task-queue-capacity: 1024
```

- `enabled` 是总开关，默认关闭；关闭时不要求配置密钥，也不会注册加解密过滤器。
- `request.enabled` 是入参解密总开关；只有同时命中 `@ApiCrypto(request = true)` 的接口才会解密。带请求体的方法必须使用 JSON 媒体类型并提交合法加密信封；明文 body、缺失/伪造 Content-Type 和明文 query 参数都会被拒绝，不允许降级绕过。
- `response.enabled` 是出参加密总开关；只有同时命中 `@ApiCrypto(response = true)` 的接口才会加密 JSON 响应。除 HEAD、1xx、204、205、304 等协议上无响应体的情况外，该方向必须声明非流式 JSON 媒体类型并产生可加密载荷。标准 `ApiResponse` 加密 `data` 字段，`code/message/timestamp` 等外层状态保持明文；`data` 为 `null` 时也会以加密信封表示并写入加密响应头。文件下载、SSE、表单等非 JSON 流量不应标注 `@ApiCrypto(response = true)`；如果误标，框架会失败关闭并返回服务端错误，不会明文透传。
- `runtime` 为请求、响应和查询信封设置明确聚合上限，并使用有界专用工作池执行 PBKDF2、JSON 编解码和对称加密；超过请求上限返回 413，超过响应上限按服务端错误快速失败。NDJSON、`stream+json`、SSE 和文件流必须保持未标注的流式契约，不参与聚合加密。
- 请求和响应密钥必须与相应客户端实现一致；信封的 `algorithm` 必须与服务端配置的 `strategy` 精确匹配，不允许协商或降级；框架不约束客户端环境变量名称。
- 前端启动时可读取 `/web-plus/api-crypto/config` 获取总开关、入参/出参开关、策略、keyId、请求头、查询参数名和 `@ApiCrypto` 端点摘要；该接口不返回密钥，也不会被加密过滤器处理。端点摘要只用于发现和诊断，客户端仍应按自身 API 契约决定是否加密；服务端以 Spring 的完整映射条件为权威。
- 默认响应头为 `X-Api-Crypto` 和 `X-Api-Crypto-Key-Id`，查询参数为 `__api_crypto`；信封字段为 `encrypted/version/algorithm/keyId/iv/salt/data/tag`。
- `ReadOnlyBaseController` 只内置分页 `list` 与 `detail` 查询接口，适用于投影和大数据集读取；`BaseController` 在此基础上增加写入和导入接口。两者的所有端点默认都是标准 JSON，业务 Controller 或方法必须显式标注 `@ApiCrypto` 才启用载荷加密；路径名称（包括 `/internal/**`）不会改变该规则。业务侧导出、下载、SSE 等流式接口应由领域 Controller 按其筛选条件、权限和数据上限单独定义，且不要标注加密；若 Controller 类级别使用了 `@ApiCrypto`，这些方法应显式覆盖为 `@ApiCrypto(request = false, response = false)`。

### Dify 与服务间接入边界

API 载荷加密不是 TLS、认证授权或等保合规的替代措施。Dify 的标准 HTTP 调用不实现本框架的加密信封，面向 Dify 与其他编排器的端点应使用独立的 Controller、标准 JSON，并保持未标注 `@ApiCrypto`；只有调用方能够实现同一信封协议且确有端到端载荷保密需求时才启用该注解。

- 服务间调用必须使用 HTTPS 并校验证书；需要商用密码应用安全性评估时，应由部署方案使用符合目标等级和测评方案的密码产品、协议与密钥管理设施，不能仅凭本框架的载荷算法宣称合规。
- 调用方身份应使用 mTLS、OAuth2 Client Credentials 或部署侧认可的等价服务身份机制，并配套最小权限、网络边界、限流、超时和幂等重试。
- 只传递业务所需的最少数据；访问日志和审计记录保留 TraceId、调用方、接口、结果与耗时，不记录密钥、完整明文请求体或敏感响应体。
- 禁止依据路径、User-Agent、缺少加密头或解密失败自动回退为明文。同一路径存在多个 Spring 映射条件时，框架按完整的 method、path、params、headers、consumes、produces 和自定义条件选择实际端点，只有最终命中的端点显式标注时才执行载荷加解密。

```java
@ApiCrypto
@PostMapping("/orders")
public Mono<ApiResponse<OrderVO>> create(@RequestBody OrderCreateRequest request) {
    // 入参已解密为普通 JSON，请按正常 Controller 编写业务逻辑。
}

@ApiCrypto(request = false, response = true)
@GetMapping("/orders/{id}")
public Mono<ApiResponse<OrderVO>> detail(@PathVariable String id) {
    // GET 明文入参，JSON 出参加密。
}
```

## JPA Plus 仓库工厂

引入 `jpa-plus-starter` 后，JPA Plus 自动替换 Spring Data JPA 的默认 Repository 工厂。
业务应用只需按 Spring Boot 的常规规则声明或扫描 Repository，标准 `save`、`saveAll`、
`saveAndFlush` 与删除入口都会使用 JPA Plus 的字段、租户、审计和逻辑删除生命周期；
无需也不应再显式指定 `repositoryFactoryBeanClass`。

带 `@LogicDelete` 的实体调用标准删除方法时会更新删除标记，未标注该注解的实体仍按
Spring Data JPA 语义物理删除。为防止批量 SQL 绕过逻辑删除，带该注解的实体不支持
`DeleteSpecification` 与 `DeleteWrapper` 批量删除；请先查询实体后调用 `delete` 或 `deleteAll`。

## JPA Plus 多租户集成

JPA Plus 的多租户隔离覆盖 QueryWrapper 查询和 Hibernate 普通查询。`web-plus-web` 自动注册 `TenantIdProvider`，从 web-plus 当前用户 SPI 读取 `tenantId`。

继承 `TenantEntity` 的实体保存时，`tenantId` 会由 jpa-plus 在保存前按当前租户自动补齐。需要自定义字段名或占位值时，使用 jpa-plus 原生配置：

```yaml
jpa-plus:
  tenant:
    property: tenantId
    column: tenant_id
    placeholder-values: 0
```

跨租户读取、超级管理员放行等策略不在 Web Plus 中硬编码；业务侧应通过自定义 `TenantIdProvider`、jpa-plus 租户相关 Bean 或关闭特定租户能力显式表达。

## 发布

发布元数据统一从 `gradle.properties` 中的 `pom.*` 读取，模块版本统一从 monorepo 根目录 `gradle/module-versions.properties` 读取。能力族内部模块使用 Gradle `project(...)` 依赖；发布后的消费方只使用 Maven Central 中的 `io.github.guanxiangkai:web-plus-*` Maven 坐标。
