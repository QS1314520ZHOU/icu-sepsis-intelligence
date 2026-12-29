# ICU-05 生产路径修复：K1 窗口（K-02b）与补液实际量（K-02c）（2026-12-25）

范围：仅后端 ICU-05（`backend/`）。不连生产库、不触发生产评估；全部验证为合成 fixture。
临床定版不变：疑似/`pending_review` 不进正式分母；缺失 ≠ 阴性/正常/0；医嘱/标称量 ≠ 实际执行量。

## 1. K1 窗口：依据、定义、生产路径

### 证据对照（冲突如何裁决）

| 来源 | 内容 |
|---|---|
| quality 原版 `docs/ICU05_CALCULATION_SPEC.md` §2.3 | 门控窗口 T0−24h～T0+6h，用于 S1–S4、K1–K2 |
| 同文档 §3.3（K1 专属行） | K1 取 T0−2h～T0+1h 内最近值 |
| quality 原版 `db.py` 初始乳酸 | 查询下限 T0−2h；初始值 = ≤T0+1h 的最新值，无则取 [T0,T0+6h] 第一个 |
| 本地已确认修订（2026-11-06，docs/22） | 选值方式改为窗口内最高有效乳酸 ≥2 mmol/L；窗口当时因上述冲突未定，生产路径不填窗口，K1 恒无法判定、`septic_shock` 不可达、分母恒 0 |

裁决：§3.3 是 K1 专属定义，优先于 §2.3 通用门控窗口（通用窗口继续用于器官/感染/K2，不套用为 K1 窗口）；
选值保留本地已确认的最高值，不回退到原版「最近初始值」。

**K1 定义（本次落地）**：窗口 `[max(T0−2h, 本次入院时间), T0+1h]`（闭区间），取窗口内单位已确认（mmol/L）、
有限、非负乳酸的最高值，≥2.0 mmol/L 成立。窗口未关闭（asOf < T0+1h）时最高值 <2 或缺失保持无法判定
（`K1_WINDOW_OPEN`），不按不满足计；≥2 可提前成立。缺失 `DATA_MISSING_LAC`、来源失败 `SOURCE_ERROR`，
均不进分母、不按阴性计。

未采纳项（保留为待临床确认分叉）：原版「T0+1h 前无乳酸时回退取 [T0,T0+6h] 第一个值」。在最高值选值下
把窗口延伸到 +6h 会改变已确认选值语义，故不采纳；此类病例 K1 为缺失无法判定，单列不进分母。

### 生产路径如何传入

`Icu05SourceReader.collect` 在取得 T0 后调用 `Icu05Rules.applyK1Window(e)` 填
`k1WindowStart/k1WindowEnd/k1WindowSource`，床旁卡、科室看板、研究导出共用同一评估。
乳酸既有读取范围 T0−24h～T0+6h 完整覆盖 K1 窗口，无需新增查询。未调用该方法的合成/未确认
Evidence 仍返回 `K1_WINDOW_UNCONFIRMED`（不隐式沿用门控窗口），人工覆盖 K1 的窗口确认门控不变——
生产病例窗口已确认后，审计覆盖不再被拦截，自动值与人工值并存。

规则版本升为 `ICU-05 v3-local-k1-max-window-20261225`；知识库 `icu05-rules` 升 `v3-local-20261225`。

### 分母不再恒 0 的证据（合成 fixture，非生产数据）

- `Icu05ProductionWindowFluidTest.productionEvidenceReachesSepticShockAndPoolEligibility`：
  生产形态 Evidence（applyK1Window 后）→ `septic_shock`、pool eligible=true。
- `Icu05BoardServiceTest.productionK1WindowMakesDenominatorReachableAndSuspectedExcluded`：
  看板聚合 denominator=1；仅 K2 成立的疑似病例加入后 denominator 仍为 1。
- 边界/缺失/开窗/来源失败/人工覆盖见新测试类（见 §4，实跑结果）。

## 2. 补液实际量（K-02c）：来源核查结论

现有数据路径核查（本仓 + quality 原版，只读）：

- 本仓 `Icu05SourceReader.readDrugs` 读 SmartCare `drugExe`：`startTime`、`drugList[].name`、
  `drugList[].liquidAmount`（标称袋量）、`liquidUnit`/`liquidAmountUnit`、`drugActionList`。
- quality 原版 `db.py` 补液同样只读 `drugList.liquidAmount` 并直接累计（量缺失按 0），
  无实际执行量字段。
- 全仓搜索无经核实的实际输注量字段/集合。**结论：实际执行量字段在现有路径中确实不存在。**
  缺的是：`drugExe`（或护理执行记录集合）中每条输注的实际执行量（ml）+ 单位 + 执行状态
  （未执行/部分/完成）字段，须现场确认字段名与语义后才能接入；禁止编造字段名充数，
  禁止把 `liquidAmount` 标称量或医嘱量当实际执行量。

本次实现（缺失三态 + 接入点就绪）：

- 读取层显式 `actualInfusedMl = null` 并注释原因；同一 `drugExe` 文档 `_id` 去重，防重复累计。
- 判定层 `Icu05Rules.fluid` 只累计 `actualInfusedMl`（ml，单位已确认、有限、非负）：
  - 已知实际量累计 ≥1500 ml → 达标（即使另有记录无量）；
  - 有执行记录但量缺失/部分缺失且已知量 <1500 → 无法判定 `FLUID_AMOUNT_INCOMPLETE`，缺失不按 0、
    明细不显示「累计 0」，`actualInfusedMlKnown` 为 null 或已知部分量；
  - 时窗内无补液执行记录且来源读取成功 → 未达标 `FLUID_MISSING`（与量缺失区分）；
  - 量完整且 <1500 → 未达标 `FLUID_INSUFFICIENT`；来源失败 → 无法判定 `SOURCE_ERROR`；
  - 1h 只要求开始补液，执行记录即可证明，不要求量；溶媒载体液、单袋 <100 ml 不计（原规则不变）；
  - 同一执行记录（相同 sourceId）只计一次；NaN/负值实际量按量不完整处理，不判不足。
- C3 新增结构化字段 `actualInfusedMlKnown` / `fluidRecordCount` / `amountComplete` 供下游区分三态。
- 一旦现场确认实际执行量字段，只需在 `readDrugs` 填充 `actualInfusedMl`（含单位换算与执行状态过滤），
  判定层无需改动。**在此之前 3h/6h 量达标仍不可达（除乳酸<2 且 MAP>65 默认完成路径），如实标注。**

## 3. 第一轮差异表 Java 分叉项逐项结论

| 项 | 结论 | 依据/为什么 |
|---|---|---|
| K1 窗口 | **已改**：T0−2h～T0+1h（不早于入院）传入生产路径 | §1 证据对照；专属定义优先于通用门控 |
| 乳酸选值 | 保留窗口内最高值 ≥2，不回退原版最近初始值；原版 +6h 回退未采纳 | 本地 2026-11-06 已确认最高值；回退与最高值语义冲突，待临床确认 |
| 乳酸阈值边界 | K1 ≥2（=2.0 成立）、C2 ≥4；候选引擎 >2 是另一套用途，不混用 | v3 规则与本地确认；=2 边界在 K1 明确成立 |
| MAP 阈值 | 保留 S3/C1 MAP≤65，不改原版 <70 | 本地交接明确覆盖（docs/20–21）；与 quality 正式口径仍分叉，待正式对账，代码注释已标注 |
| MAP 取值 | 保留门控/时窗内最低值，含 IBP+NIBP 并标注通道 | 原版代码仅无创、与其文档「有创+无创」不符；Java 与文档一致，不回退 |
| 确认门控 | 保留 K1∧K2，不改 s3（K2 单独或 K1∧MAP<70） | 分母定义（spec §一/§3.3）+ 本地确认；s3 会让 K2 单独进分母，与疑似不进分母定版冲突 |
| 诊断前五条/否定 | 保留前 5 条 + 否定/不确定/既往史分句分类 | 2026-12 主任规则（InfectionText）；原版全历史拼接无否定检查，不回退。诊断时间范围仍待临床确认 |
| 升压药口径 | 保留 VASO_WIDE 字典全等 + 动作序列三态；宽字典筛查独立于严格清单（字典内强心药可宽命中，但不算严格升压药），仅噪声排除表 VASO_DICTIONARY_EXCLUDE 除外 | 本地确认；原版宽口径子串+不看执行状态不回退。剂量/时长未接入，缺失不按 0 |
| 补液量 | **已接入护理静脉入量**（§6，2026-12-29）；执行单标称量不计、不与入量叠加 | 医嘱/标称 ≠ 实际执行；缺失 ≠ 0；两源无共同键叠加必重复计数 |
| B3 选取 | 保留时窗内最新抗菌 vs 最新培养（本地 v3 修订），limitations 旧文案「首剂/首次」为文档不一致 | 代码与知识库已是最新口径；本次未改 B3 逻辑 |
| 规则版本 | 升版并随响应透传（见 §1） | K1 启用属规则变更，须可追溯 |

## 4. 测试编写与实跑结果

新增 `Icu05ProductionWindowFluidTest`（17 项）：K1 窗口定义/入院下限、生产形态达
`septic_shock`+pool、闭区间边界与窗外忽略、=2.0、开窗三态、缺失/来源失败、疑似不进分母状态、
人工覆盖放行且保留自动值、MAP 65/65.1/69.9 边界与缺失、C2 =4 边界、补液达标/标称量未知/
部分量未知/已知量达标/无记录与量不足区分/重复记录去重/NaN/来源失败。
看板新增分母非零+疑似排除 1 项。更新知识库与质控报告旧断言 2 处。未删任何原测试。

**已实跑**（2026-12-28）：本地 AI 工作区全量 562 项、0 失败、6 跳过；本机
（Temurin JDK 17 + Maven，Java 连不上 localhost，排除依赖 localhost 模拟 HTTP 的
`AiAssistServiceTest`、`LlmClientParseTest`、`BlbcjlClientTest` 三类）运行 510 项、
0 失败、0 错误、6 跳过，BUILD SUCCESS。被排除三类以本地 AI 全量结果为准。

## 5. 阻塞/待确认（集中列）

1. ~~补液实际执行量字段不存在、3h/6h 量达标不可达~~ 已由 §6 护理静脉入量接入解决；
   上游生成口径与源库一致性仍待现场确认（§6）。
2. K1 原版 +6h 回退、MAP ≤65 vs <70、K1∧K2 vs s3 与 quality 正式口径的最终对账，待临床/质控确认；
   本地候选口径已标注，不冒充正式上报率。
3. 前端 K1 开窗原因码 `K1_WINDOW_OPEN` 尚无中文标签映射（本次只改后端），页面可能显示原因码；
   病程复核草稿中「乳酸取值窗口待确认」硬编码文案未在本次范围，待后续同步。
4. Java 测试已实跑（见 §4）；真实数据联调未做，分母非零仅为合成 fixture 证明。

## 6. 补液量接入护理静脉入量（2026-12-29，字段探查实证）

字段探查报告（本地快照只读探查，原文不入仓）实证结论，本次实现一律以此为准、不猜字段：

- 静脉入量 = `SmartCare.bedside` `code=param_YaoYeti_in_hour`：`pid` 为 24 位 hex 字符串、
  `time` 为整点 Date、`fVal` 优先 `strVal` 兜底、`valid` 布尔、单位 ml，逐时实际入量，
  **含泵入药物小量**（与宿主出入量页同源；单日对账与执行单静脉液体量级一致）。
- 输血 `param_YaoShuXue_in_hour`、胃肠 `param_YaoStomach_in_hour` 为独立码，不混入静脉入量。
- `drugExe` 无实际输注量字段（全键扫描 + `liquidExe` 全空），`liquidAmount` 为标称袋量；
  与 bedside 无共同键，**严禁两边叠加求和**（必然重复计数）。
- 成人体重 = `SmartCare.patient.weight`（字符串、按 kg，非空约 19%，无字段级更新时间）；
  bedside `param_体重` 无成人数据（NICU/产房码），不用于 30 ml/kg，其既有 WEIGHT 映射
  未改动、不影响其他判定。
- `VI_ICU_ZYYZ` 为开嘱层，不参与补液累计（仅 T0 时序锚点维持原读取）。

实现口径（`Icu05SourceReader.readFluidIntake` + `Icu05Rules.fluid`）：

- 主源逐时桶：`pid $in [hex, ObjectId]` 兼容、`valid=true`、`fVal` 优先 `strVal` 兜底；
  判定窗内累计，小时桶标签 `time ∈ (T0, 窗口终点]`（T0 整点桶属 T0 前一小时不计，
  终点整点桶计入），整点标签归属为近似口径，代码注释与 limitations 已写明；
  `(pid, code, time)` 去重，同桶冲突值不静默取一、按量不完整处理。
- 负值/异常大值走 `PhysiologicRanges` 门禁（静脉入量 0–10000 ml/h、输血/胃肠 0–5000 ml/h），
  不计入并以 `gatedRecordCount` 与明细标注；桶无值同样按量不完整，缺失不按 0。
- `drugExe` 保留明细/途径证据（`drugFluidRecordCount`、1h 是否开始），标称量不计入、
  不与入量叠加；输血/胃肠单列参考量（`bloodMlKnown`/`enteralMlKnown`，明细注明不计入补液）。
- 判定语义：`actualInfusedMlKnown` 为窗内静脉入量累计（有记录量为 0 时为 0，与无记录 null
  区分）；`fluidRecordCount` 为窗内静脉入量桶数；`amountComplete` 表示窗内每个入量桶都贡献了
  合理值（执行单条目无实际量不再拖成 false）。有入量记录显示「已累计 X ml / 目标 Y ml ·
  护理出入量静脉入量（含泵入药物液体）」；有执行记录但入量未取到为无法判定
  `FLUID_AMOUNT_INCOMPLETE`；真无入量与执行记录才 `FLUID_MISSING`。新增字段只增不改
  （`fluidTargetMl`/`fluidTargetBasis`/`weightKg`/`fluidSource`/参考量等），旧键兼容。
  未读入量的旧形态 Evidence 仍走原执行单实际量路径（合成测试兼容），生产路径恒读入量。
- 目标量：体重 20–250 kg 内按 30 ml/kg（标注患者档案体重），无可用体重沿用 1500 ml 并标注。
- 研究导出 `fluidMl{1,3,6,24}h` 同步改走入量累计（入量已读时），与 C3 同源。
- 前端补液格显示累计/目标量，明细显示来源人话，不直出集合名/字段名。

待现场确认：① 静脉入量上游生成口径（是否含冲洗液、是否仅 HIS 已执行、泵入覆盖范围）；
② 院内源库与本地快照字段一致性（探查时源库不可达，上线前复核字段清单）；
③ `patient.weight` 无更新时间，体重新鲜度无法核验（`bmiChangeHistoryList` 可作参考，未接入）。
