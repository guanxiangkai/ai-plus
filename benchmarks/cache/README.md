# 缓存并发基准

用两个独立构建的工作树比较缓存调用。工具只依赖 Linux、GraalVM JDK 25、Python 3.10 以上版本和项目的 Gradle 依赖缓存。运行时不连接 Redis、数据库或业务服务。所有数据均由测试程序生成。

## 复现

在开发环境准备两个干净工作树，把 `A`、`B` 设为其绝对路径，`BASE_REV`、`HEAD_REV` 设为各自的完整提交号，`OUT` 设为仓库外尚不存在的目录。使用同一套 JDK、Gradle 缓存和 JVM 参数。构建任务须在各自工作树执行。

```sh
set -eu
for tree in "$A" "$B"; do
  (cd "$tree" && ./gradlew --no-configuration-cache \
    :jpa-plus:jpa-plus-starter:jar :redis-plus:redis-plus-core:jar :web-plus:web-plus-dict:jar)
done
python3 -B benchmarks/cache/prepare.py "$A" "$B" "$OUT" --base "$BASE_REV" --head "$HEAD_REV"
```

准备阶段检查提交对应的源码树、模块版本、依赖锁和工作树状态。两侧第三方依赖必须一致。HdrHistogram 读取项目锁定的版本。测试程序只编译一次，两侧复用相同字节码。产物和运行日志均保留在仓库外。

以下命令供开发验证或隔离测试流水线执行。每次启动前核对 SHA-256 清单。保留标准错误，先检查退出码，再汇总。测试环境由自动流水线执行，开发预跑和测试数据分开保存。

```sh
python3 -B "$OUT/run.py" --threads 64 --forks 3 > results.csv
python3 -B benchmarks/cache/summarize.py results.csv --threads 64 --forks 3 \
  --base "$BASE_REV" --head "$HEAD_REV" > summary.csv
```

省略 `--threads` 时同时测 1 和 64 个线程。用 `--cases` 筛选场景时，汇总命令使用相同参数。`--quick` 只做冒烟检查。正式运行每个场景、每个版本、每轮单独启动 JVM，交替顺序。JVM 使用 G1、128 MiB 初始堆、256 MiB 最大堆和 4 个逻辑处理器。处理器数量提示不等于绑核，运行器应分配相同的 CPU 和内存。

## 场景与指标

| 场景 | 测量内容 |
|---|---|
| dict-hot、dict-wide | 调用 CachedDictProvider.getItems。每个字典含 8 项，TTL 300 秒。回源在内存中生成数据，统计实际加载次数。 |
| dict-wave | 每轮同时请求一个刚失效的字典。模拟数据源最多 8 个并发请求，每次持有连接约 2 毫秒。预热 50 轮，正式 200 轮，记录每轮回源次数。 |
| lua-hot、lua-wide | 调用 DefaultRedisScriptExecutor.execute。后端只校验脚本和返回类型，排除网络、脚本执行和 Redis 服务端开销。 |
| spel-hot、spel-wide | 通过 InvocationContextSpelSupport.resolveToString 实际解析求值，校验结果。 |
| web-hot | 每个线程独占一个 DTO，复用翻译器，测 DictTranslator.translate 的字段绑定与标签写入。标签由本地存储替身返回。 |

常规场景预填充全部键，预热 3 秒，采样 5 秒。hot 使用 32 个键，wide 使用 8,192 个键，各线程以固定种子的伪随机序列独立访问。wide 用于观察容量不足导致的重载和内存取舍。Web 场景使用一个 DTO 类型，32 个值不等于 32 个元数据条目。

- 采用闭环并发。吞吐量等于完成调用数除以总耗时，冷启动波次包含同步等待。每次延迟只统计方法调用和结果检查，使用 HdrHistogram 记录纳秒值，保留两位有效数字。极短操作含计时开销，结果不能直接换算为业务接口 QPS。
- 每次调用都检查返回结果，失败、超时或不完整数据会终止测试或拒绝汇总。每项指标取各轮中位数，不混合各轮分位数。相对变化以基线为分母，基线为零时留空。
- peak_kib 为进程从启动到采样结束的 Linux VmHWM，包含预热、JVM、线程和测试工具。live_bytes 为采样结束后请求 GC 并保留测试对象时的整个 JVM 已用堆。两项需分别比较。GC 次数和耗时按计时窗口取差值，不含结束时主动请求的 GC。
- dict-wave 的 loads_per_wave 由加载总数除以波次数得到。其他场景的 loads 只统计采样期的字典加载，分析命中情况时应同时看操作数。进程内替身没有复现实际数据库或 Redis 的服务时间分布。

## 单独比较容量

用 `--extra-capacity 8192` 让三个 wide 场景分别增加一组候选进程。原有 A、B 两组保持默认值。第三组只给 B 设置 `redis-plus.spel.cache.maximum-size`、`redis-plus.script.cache.maximum-size` 和 `jpa-plus.dict.cache.maximum-size` 三个 JVM 系统属性，轮换运行顺序。在运行前确认候选实现支持这些属性。原始 CSV 的 revision 列将该组标记为 `提交号@8192`。

```sh
set -eu
set -- --threads 64 --forks 3 --extra-capacity 8192 \
  --cases dict-hot dict-wave dict-wide lua-hot lua-wide spel-hot spel-wide
python3 -B "$OUT/run.py" "$@" > capacity.csv
python3 -B benchmarks/cache/summarize.py capacity.csv --base "$BASE_REV" --head "$HEAD_REV" \
  "$@" > capacity-summary.csv
python3 -B benchmarks/cache/test_summary.py
```

汇总文件中 base_revision 和 head_revision 分别标识对照两侧。先看默认值下的实现差异，再看同一候选在不同容量下的差异。每千次调用的加载数与每波完成时间分别记录为 loads_per_1000_ops 和 ms_per_wave。提高条目上限通常会增加保留对象，需结合活跃键数量、对象大小、峰值 RSS、GC 后堆和回源成本选择容量。
