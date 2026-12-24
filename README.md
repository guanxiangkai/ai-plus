# AI Plus

AI Plus 是 JPA Plus、Redis Plus 与 Web Plus 的 Java monorepo，并提供独立的 Artifact Plus 制品构建工具。三个运行时能力族和构建工具共享质量门禁；48 个 Maven 模块独立维护版本。

## 仓库结构

| 目录 | 职责 | 模块数量 |
| --- | --- | ---: |
| `jpa-plus/` | JPA 查询、字段治理、拦截、审计、多数据源与分片 | 8 |
| `redis-plus/` | Redis 核心、锁、缓存、限流、幂等、队列与治理 | 19 |
| `web-plus/` | WebFlux、安全、业务授权、防护、日志、文档、Excel、消息、任务与调用保护 | 18 |
| `artifact-plus/` | 业务 JAR 的可选成员混淆、完整制品签名、Gradle/Maven 接入与独立验签 | 3 |

根 Gradle composite build 会把 Web Plus 使用的 JPA Plus、Redis Plus Maven 坐标替换为同仓源码模块，因此一次构建可以验证完整依赖图。

业务项目通过 [Artifact Plus 构建配置](artifact-plus/README.md) 选择是否保护最终业务 JAR。
该工具不进入业务运行时依赖；默认关闭，启用后输出独立制品及可选签名。部署端必须使用独立可信公钥验签。

## 设计与扩展

```mermaid
flowchart TD
    App[消费方应用] --> Web[Web Plus 按需模块或 Starter]
    App --> Jpa[JPA Plus 能力模块与 Starter]
    App --> Redis[Redis Plus 能力模块与单能力 Starter]
    Web -->|公开 Maven API| Jpa
    Web -->|公开 Maven API| Redis
    Jpa --> Persistence[Spring Data JPA / Hibernate / JDBC]
    Redis --> Storage[Spring Data Redis / Redisson / Caffeine]
    Web --> Reactive[WebFlux / Reactor / Micrometer]
```

三个能力族按领域拆分并独立构建。普通模块提供 API、SPI 和实现，自动配置根据类路径、
配置和用户 Bean 决定是否装配；消费方可以按需选择能力，无需复制框架内部代码。

| 变化点 | 设计方式 | 现有实现 |
| --- | --- | --- |
| 查询与字段治理 | 策略与有序处理链 | SQL 方言编译器、拦截器、字段处理 SPI |
| CRUD 用例 | 模板方法与组合 | 基础服务固定查询流程，通过查询规格和响应转换器扩展 |
| Redis 后端与运行策略 | 工厂与策略 | 队列工厂、重试、毒消息隔离、缓存回源保护 |
| 框架集成 | 适配器 | Spring Cache 适配、Spring Data Repository 集成 |
| 观测与业务回调 | 事件与观察接口 | Micrometer 指标、审计事件和日志 SPI |

JPA 映射计划通过 `ClassValue` 按实际类型隔离，由 Caffeine 管理每类型最多 256 个投影组合；
有序标签列表是缓存键，避免拼接字符串歧义。SQL `NULL` 会覆盖引用字段的初始值，基本类型保留
构造器初始化值。Keyset 分页读取私有及继承字段，无法提取排序字段时显式报错。

Redis Stream 的交付状态在 ACK 调用成功返回后才变为已确认；失败可以重试，并发确认串行执行。
Web 响应转换链使用每个策略的返回值，允许返回新对象和不可变列表，分页元数据保持不变。

## 技术选型依据

完整版本清单见各能力族的 Version Catalog。
核验范围、候选版本与架构取舍见 [技术基线与采用依据](TECHNOLOGY.md)。

| 项目 | 采用版本或方案 | 依据与边界 |
| --- | --- | --- |
| Java | Oracle GraalVM 25（由 setup-java 解析最新 GA 修复版） | 统一工具链基线，不启用预览特性 |
| Spring Boot | 4.2.1 | [官方稳定发布](https://github.com/spring-projects/spring-boot/releases/tag/v4.2.1) |
| Spring Cloud | 2026.0.1 | [官方兼容矩阵](https://spring.io/projects/spring-cloud/)对应 Boot 4.2.x |
| Gradle | 9.9.4 | [官方版本元数据](https://services.gradle.org/versions/current)与 Wrapper SHA-256 一致 |
| Redis 原语 | Redisson 4.9.0、Bucket4j 8.23.0 | 复用分布式锁和令牌桶实现，保持已有 SPI |
| 查询映射缓存 | Caffeine，由 Boot BOM 托管 | [官方容量淘汰机制](https://github.com/ben-manes/caffeine/wiki/Eviction)与[原子加载](https://github.com/ben-manes/caffeine/wiki/Population)，无需自研 LRU |
| Lombok | 1.18.48 | [官方发布说明](https://projectlombok.org/changelog)；FreeFair 统一配置编译、测试和 delombok |
| NullAway | 0.14.4 | [官方修复说明](https://github.com/uber/NullAway/releases/tag/v0.14.4)；搭配 Error Prone 2.54.0，保持默认检查模式 |
| 制品保护 | ProGuard 7.10.0、JDK RSA-PSS | 独立构建工具；成员混淆、完整 JAR 签名与部署端验签分别负责不同边界 |
| 构建 API 与工具 | Maven API 3.10.3、Versions Plugin 0.67.0 | Maven 3 稳定 API；不采用 Maven 4 RC |

依赖升级需要 Linux CI 验证编译器、生成代码、自动装配与回归行为。版本已发布或源码已修改，
都不能替代构建通过的证据。现有 Gradle 配置缓存、Version Catalog、Spring BOM、
Redisson、Caffeine、Spring Cloud Stream 与 Micrometer 继续作为复用基础；
新增抽象只服务具体变化点。

## 选择依赖

仅接入 WebFlux 和认证时使用 web-plus-starter。持久化 CRUD 使用 web-plus-jpa。
需要防重复提交、限流、日志、字典、文档、Excel、Kafka 和 PowerJob 的应用可选择
web-plus-full-starter。接口保护须显式引入 web-plus-protection 或完整入口，软件许可独立选择。
只用字典时引入 web-plus-dict 即可。各模块版本以版本清单为准。

## 坐标与版本

- Group：`io.github.guanxiangkai`
- Registry：Maven Central
- 权威版本文件：`gradle/module-versions.properties`

例如：

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.guanxiangkai:jpa-plus-starter:<version>")
    implementation("io.github.guanxiangkai:redis-plus-starter:<version>")
    implementation("io.github.guanxiangkai:web-plus-starter:<version>")
}
```

Maven Central 的公开制品无需读取凭据。版本以本仓库的模块版本文件和 Central 实际可用坐标为准。

## 构建与验证

依赖、构建和测试在 GitHub 托管的 Linux CI 环境执行：

```bash
./gradlew buildAll --no-daemon
./gradlew generatePomAll --no-daemon
python3 .github/scripts/verify-build.py
python3 .github/scripts/verify-artifact-maven.py
```

CI 生成全部模块的 POM，核对发布坐标、模块版本、内部依赖与 Caffeine 运行时范围，
并确认关键回归测试报告存在且未被跳过。元数据验证不执行签名或制品发布。
Artifact Plus 测试使用一次性测试密钥，覆盖真实 ProGuard、Gradle/Maven 消费方、Boot JAR 启动、
标准 RSA-PSS 签名互通和失败拒绝；测试不使用发布凭据或向外部仓库上传制品。

## 依赖治理

Spring Boot BOM 负责依赖版本对齐。各模块的 `gradle.lockfile` 固定本仓构建实际解析的编译、运行、测试和注解处理依赖，覆盖 Web 日志模块的独立消费者测试。锁文件仅用于本仓构建，不向下游增加强制约束。

更新版本目录后，在仓库根执行 `./gradlew buildAll generatePomAll --write-locks`，审查锁文件差异并随升级一起提交。再执行 `./gradlew buildAll generatePomAll` 和 `python3 .github/scripts/verify-build.py`。CI 以严格模式校验锁文件。Dependabot 提交也需要经过同一流程。

**令牌兼容性**：Web 安全模块只接收不超过 64 KiB 的三段式未压缩签名令牌。使用压缩令牌的外部签发方需先改成未压缩 JWS 并重新签发。内置签发格式保持不变。许可证沿用既有的受限头部规则。JJWT 0.13.0 仍受 [GHSA-j78m-9g88-c867](https://github.com/advisories/GHSA-j78m-9g88-c867) 标记，需跟踪上游修复。

## 发布

提交并晋级到 `main` 后，在 GitHub Actions 手工运行“发布 Maven 模块”并输入模块清单。发布前执行完整构建、测试和 POM 校验，实际发布版本以 `gradle/module-versions.properties` 为准；标签不会自动发布制品。

发布通过 Central Portal 完成，并使用 GitHub Actions Secret 注入短期 Maven Central 用户令牌与内存 GPG 私钥。仓库、日志和构建产物不保存这些凭据。

## 人工发布审查工具的接入边界

`.github/scripts/verify-release-security-review.py` 是待接入的只读核验工具，当前发布工作流
未调用它，CI 仅运行模拟 GitHub API 的契约测试。脚本绑定当前 Actions SHA、main 的手工发布上下文、
同 SHA 的最新安全审查运行和 Environment 人工批准，缺少证据即失败；Python 优化模式不会关闭校验。

正式接入前必须预先配置独立用户审批人、`independent-security-review` 环境的必需审批、
禁止自行审批与管理员绕过，并独立保护安全审查工作流及其实际扫描内容。当前工具只支持直接 User
审批人，团队成员身份与重新运行的审批关联尚不支持；环境规则更新后需要重新形成审查证据。
API 返回成功或普通密钥扫描通过都不能替代这些前提，脚本不会自动创建环境或修改权限。
