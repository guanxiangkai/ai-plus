"""在 Linux CI 核验真实生成的 POM 和测试报告，不签名或发布制品。"""

from pathlib import Path
import tomllib
import xml.etree.ElementTree as ET


def verify(condition: bool, message: object) -> None:
    """校验发布证据；即使 Python 开启优化模式也不能跳过门禁。"""
    if not condition:
        raise RuntimeError(str(message))


root = Path(__file__).resolve().parents[2]
versions = dict(
    line.split("=", 1)
    for line in (root / "gradle/module-versions.properties").read_text().splitlines()
    if line and not line.startswith("#")
)
namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
group = "io.github.guanxiangkai"
public_dependencies = {
    "web-plus-license-starter": {"web-plus-license"},
    "jpa-plus-interceptor": {"jpa-plus-query"},
    "jpa-plus-starter": {"jpa-plus-query", "jpa-plus-interceptor"},
    "redis-plus-queue-starter": {"redis-plus-queue"},
    "redis-plus-starter": {"redis-plus-queue-starter", "redis-plus-datasource-starter"},
    "web-plus-jpa": {"jpa-plus-starter", "web-plus-entity", "web-plus-web"},
    "web-plus-dict": {"redis-plus-cache-starter"},
    "web-plus-starter": {"web-plus-web", "web-plus-security", "web-plus-error"},
    "web-plus-full-starter": {"web-plus-starter", "web-plus-jpa", "web-plus-dict"},
}
boot_versions = {
    family: tomllib.loads((root / family / "gradle/libs.versions.toml").read_text())[
        "versions"
    ]["spring-boot"]
    for family in ("jpa-plus", "redis-plus", "web-plus")
}

internal_graph = {name: set() for name in versions}
for module, version in versions.items():
    family = module.split("-plus-", 1)[0] + "-plus"
    pom_file = root / family / module / "build/publications/mavenJava/pom-default.xml"
    pom = ET.parse(pom_file).getroot()
    verify(pom.findtext("m:groupId", namespaces=namespace) == group, f"{module}: groupId 不匹配")
    verify(pom.findtext("m:artifactId", namespaces=namespace) == module, f"{module}: artifactId 不匹配")
    verify(pom.findtext("m:version", namespaces=namespace) == version, f"{module}: 发布版本不匹配")
    managed = pom.findall("m:dependencyManagement/m:dependencies/m:dependency", namespace)
    verify(family == "artifact-plus" or any(
        dependency.findtext("m:groupId", namespaces=namespace) == "org.springframework.boot"
        and dependency.findtext("m:artifactId", namespaces=namespace) == "spring-boot-dependencies"
        and dependency.findtext("m:version", namespaces=namespace) == boot_versions.get(family)
        and dependency.findtext("m:type", namespaces=namespace) == "pom"
        and dependency.findtext("m:scope", namespaces=namespace) == "import"
        for dependency in managed
    ), f"{module}: 缺失对应版本的 Spring Boot BOM 导入")
    dependencies = pom.findall("m:dependencies/m:dependency", namespace)
    published_api = set()
    for dependency in dependencies:
        if dependency.findtext("m:groupId", namespaces=namespace) == group:
            target = dependency.findtext("m:artifactId", namespaces=namespace)
            actual = dependency.findtext("m:version", namespaces=namespace)
            internal_graph[module].add(target)
            verify(target in versions, f"{module}: 未知内部模块 {target}")
            verify(actual == versions[target], f"{module}: {target} 版本 {actual} 不匹配")
            if dependency.findtext("m:scope", namespaces=namespace) == "compile":
                published_api.add(target)
    missing_api = public_dependencies.get(module, set()) - published_api
    verify(not missing_api, f"{module}: 缺失公开 compile 依赖 {sorted(missing_api)}")
    if module in {"web-plus-core", "web-plus-resilience"}:
        scopes = {
            (dep.findtext("m:groupId", namespaces=namespace), dep.findtext("m:artifactId", namespaces=namespace)):
                dep.findtext("m:scope", namespaces=namespace)
            for dep in dependencies
        }
        resilience = {name: scope for (org, name), scope in scopes.items() if org == "io.github.resilience4j"}
        if module == "web-plus-core":
            verify(not resilience, "核心模块不应引入 Resilience4j")
        else:
            verify(scopes.get(("io.projectreactor", "reactor-core")) == "compile", "Flux 需要公开 Reactor")
            verify(resilience == {"resilience4j-bulkhead": "runtime", "resilience4j-circuitbreaker": "runtime"},
                   "调用保护的实现依赖应限制在运行时")
    if module == "web-plus-job":
        expected = {"vertx-core", "vertx-web", "scala-library", "guava", "commons-io"}
        exported = {
            item.findtext("m:artifactId", namespaces=namespace)
            for item in dependencies
            if item.findtext("m:scope", namespaces=namespace) == "compile"
        }
        verify(expected <= exported, f"任务协议依赖未覆盖消费端编译类路径 {expected - exported}")
    if module == "jpa-plus-query":
        caffeine = [
            dependency
            for dependency in dependencies
            if dependency.findtext("m:groupId", namespaces=namespace)
            == "com.github.ben-manes.caffeine"
            and dependency.findtext("m:artifactId", namespaces=namespace) == "caffeine"
        ]
        verify(len(caffeine) == 1, "查询模块必须声明唯一 Caffeine 依赖")
        verify(caffeine[0].findtext("m:scope", namespaces=namespace) == "runtime",
               "Caffeine 必须作为实现依赖发布")
    if module in {"web-plus-log", "web-plus-security"}:
        for dependency_group, artifact in (("org.springframework", "spring-aop"), ("org.aspectj", "aspectjweaver")):
            runtime_dependencies = [dependency for dependency in dependencies
                                    if dependency.findtext("m:groupId", namespaces=namespace) == dependency_group
                                    and dependency.findtext("m:artifactId", namespaces=namespace) == artifact]
            verify(len(runtime_dependencies) == 1, f"{module}: 必须发布唯一 {artifact} 依赖")
            verify(runtime_dependencies[0].findtext("m:scope", namespaces=namespace) == "runtime",
                   f"{module}: {artifact} 必须作为 runtime 依赖发布")
    print(f"POM 已核验: {module}:{version}")

# 按发布后的内部依赖闭包检查，防止可选功能通过间接依赖再次进入最小入口。
def reachable(start: str) -> set[str]:
    seen = set()
    pending = [start]
    while pending:
        module = pending.pop()
        if module not in seen:
            seen.add(module)
            pending.extend(internal_graph[module])
    return seen


verify(not internal_graph["web-plus-resilience"], "调用保护应能独立使用")
verify("web-plus-resilience" not in reachable("web-plus-full-starter"), "出站调用保护应显式接入")
minimal = reachable("web-plus-starter")
verify(minimal == {"web-plus-starter", "web-plus-core", "web-plus-web",
                   "web-plus-security", "web-plus-error"}, f"最小 Web 闭包异常 {minimal}")
verify("redis-plus-starter" not in reachable("web-plus-dict"), "字典不能引入 Redis 全量入口")
verify({"web-plus-protection", "web-plus-log", "web-plus-job", "web-plus-excel", "web-plus-mq",
        "web-plus-dict", "web-plus-doc", "web-plus-jpa"} <= reachable("web-plus-full-starter"),
       "完整 Web 入口缺少可选能力")

# 检查对应源码的真实 JUnit 报告，防止构建成功但关键回归用例未被发现。
required_suites = {
    "io.github.guanxiangkai.web.plus.security.aspect.ReactivePermissionTest",
    "io.github.guanxiangkai.jpa.plus.query.executor.KeysetPaginationTest",
    "io.github.guanxiangkai.jpa.plus.sharding.CrossShardSeekTest",
    "io.github.guanxiangkai.redis.plus.autoconfigure.IdempotentOwnershipTest",
    "io.github.guanxiangkai.web.plus.mq.KafkaCompressionTest",
    "io.github.guanxiangkai.web.plus.web.client.ExternalHttpClientTest",
    "io.github.guanxiangkai.web.plus.excel.support.WorkbookStreamingTest",
    "io.github.guanxiangkai.web.plus.license.LicenseTokensTest",
    "io.github.guanxiangkai.web.plus.license.LicenseKeysTest",
    "io.github.guanxiangkai.web.plus.license.runtime.LicenseRuntimeTest",
    "io.github.guanxiangkai.web.plus.doc.autoconfigure.SpringdocOpenApiIntegrationTest",
    "io.github.guanxiangkai.web.plus.web.crypto.ApiCryptoServiceTest",
    "io.github.guanxiangkai.web.plus.web.filter.ApiCryptoWebFilterTest",
    "io.github.guanxiangkai.redis.plus.ratelimit.impl.Bucket4jTokenBucketRateLimiterTest",
    "io.github.guanxiangkai.artifact.plus.signing.ArtifactSignaturesTest",
    "io.github.guanxiangkai.artifact.plus.ArtifactProtectorTest",
    "io.github.guanxiangkai.artifact.plus.KeepRulesTest",
    "io.github.guanxiangkai.artifact.plus.ToolProcessTest",
    "io.github.guanxiangkai.artifact.plus.gradle.ArtifactProtectionPluginTest",
    "io.github.guanxiangkai.web.plus.resilience.CallGuardTest",
    "io.github.guanxiangkai.web.plus.core.delivery.DeliveryTest",
    "io.github.guanxiangkai.web.plus.core.tree.TreeAssemblerTest",
    "io.github.guanxiangkai.web.plus.core.domain.vo.BaseVOInheritanceTest",
    "io.github.guanxiangkai.web.plus.core.converter.EntityConverterTest",
    "io.github.guanxiangkai.web.plus.log.RuntimeConsumerAutoConfigurationTest",
    "io.github.guanxiangkai.web.plus.security.password.ProtocolPasswordEncoderTest",
    "io.github.guanxiangkai.jpa.plus.query.executor.KeysetCursorExtractorTest",
    "io.github.guanxiangkai.jpa.plus.query.plan.MappingPlanCacheTest",
    "io.github.guanxiangkai.jpa.plus.query.plan.MappingPlanCompilerTest",
    "io.github.guanxiangkai.redis.plus.queue.impl.RedisStreamQueueTest",
    "io.github.guanxiangkai.redis.plus.autoconfigure.datasource.RedisPlusDataSourceAutoConfigurationTest",
    "io.github.guanxiangkai.web.plus.web.service.impl.BaseServiceImplTest",
    "io.github.guanxiangkai.web.plus.core.config.ClientIpAutoConfigurationTest",
    "io.github.guanxiangkai.web.plus.core.net.TrustedProxyClientIpResolverTest",
    "io.github.guanxiangkai.web.plus.log.filter.ClientIpResolverInjectionTest",
    "io.github.guanxiangkai.web.plus.protection.filter.DebounceFilterClientIpResolverTest",
    "io.github.guanxiangkai.web.plus.security.client.TenantForwardingExchangeFilterFunctionTest",
    "io.github.guanxiangkai.web.plus.log.autoconfigure.TracePropagationAutoConfigurationTest",
}
seen = set()
totals = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
for report in root.glob("*-plus/*/build/test-results/*/TEST-*.xml"):
    suite = ET.parse(report).getroot()
    for key in totals:
        totals[key] += int(suite.get(key, "0"))
    name = suite.get("name")
    if name in required_suites:
        verify(int(suite.get("tests", "0")) > 0, f"回归套件未执行: {name}")
        verify(int(suite.get("skipped", "0")) == 0, f"回归套件包含跳过用例: {name}")
        seen.add(name)
        print(f"回归套件已核验: {name}, tests={suite.get('tests')}")
verify(seen == required_suites, f"缺失回归报告: {sorted(required_suites - seen)}")
verify(totals["failures"] == totals["errors"] == 0, totals)
print(f"测试报告合计: {totals}")
