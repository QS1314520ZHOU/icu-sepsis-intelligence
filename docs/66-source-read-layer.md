# 66 · clinical-data 读取层与源集合（M2 落地准备）

> 依据：2026-12-25 本地只读审计（SmartCare/DataCenter 集合与字段实测）。本文只记录
> 代码现状与待本地验证项，不宣称已完成真实联调。

## 现状：两条读取路径

- `CLINICAL_SOURCE_MODE=smartcare`（默认）：`SmartCareClinicalDataProvider` →
  `SmartCareSourceReader`，直读真实源集合：
  SmartCare `patient` / `bedside`（生命体征、GCS/RASS、FiO2、PEEP、尿量、氧疗途径）/
  `score`（gcsScore/sofa/apacheII 总分）/ `bGATemp`（乳酸、P/F）/ `configParam`（单位字典）/
  `nurseRecords` + `tubeExe`（器官支持设备信号）；
  DataCenter 检验明细（乳酸、PLT、TBIL、肌酐），按 `hisPid` + `authTime` 关联。
- `CLINICAL_SOURCE_MODE=demo`：`MongoClinicalDataProvider` 读业务库
  `sepsis_clinical_observation` 演示种子。该集合在 SmartCare/DataCenter 均不存在
  （审计 M2），它只是演示存储，不得冒充医院源；`clinical-data` 响应中以
  `sources[].status=demo_store` 明确标识。

## 本轮改动

- 集合名全部配置化（`app.source.collections.*` / `SOURCE_COLLECTION_*` /
  `SOURCE_LAB_DETAIL_COLLECTIONS`），默认值即审计证实的真实集合；覆盖为空白启动报错，
  不猜集合名。检验明细默认含带日期后缀的历史快照集合，快照替换后必须更新配置。
- `clinical-data` 响应新增（增量字段，旧字段不变）：
  - `sources[]`：逐源 `{source, collection, status, records}`，status 为
    `ok/partial/unavailable/collection_missing/not_applicable/demo_store`。
    集合不存在（Mongo 读为空）与读取失败不再伪装成“无数据”。
  - `excludedFutureTimeCount` / `excludedInvalidTimeCount`：bedside/score/检验中
    未来时间（> asOf）与异常时间（缺失/非日期类型）被窗口剔除的条数；
    无法计数时为 `null`，不报 0。bGATemp 嵌套时间未纳入计数。
  - `latestEventTime` / `dataAgeMinutes`：数据新鲜度，源滞后时明确可见。
- `score` 总分读取补审计证实的子对象位置：`gcsScore.score`、`sofa.totalScore`、
  `apacheII.totalScore`（顶层 `total` 优先）；不由分项推导总分。
- 尿量 `URINE_OUTPUT` 保留数值但标注时间桶/累计口径待确认，不换算 ml/h。
- 启动校验：`CLINICAL_SOURCE_MODE` 非 demo/smartcare、或 smartcare 缺
  `SMARTCARE_MONGO_URI`/`DATACENTER_MONGO_URI` 时明确报错；异常信息不回显 URI。
- `scripts/iframe.env.example` 去除真实内网地址，补全占位与集合覆盖项。

## 待本地验证（B 类，未联调）

1. DataCenter 检验 `itemCode` 精确拼写全集（现映射 PLT/platelet/TBIL/sCr/CREA/Cr/cr/KWSCR
   与乳酸 `LAC\d*|乳酸` 正则）及各编码单位；审计证实项目存在，未逐编码证实拼写。
2. `param_urine` 是否真实存在（审计仅证实 `param_niaoLiang`）；尿量时间桶/累计语义与单位。
3. `param_FiO2` 与 `param_XiYangNongdu` 优先级（后者单位缺失，现未映射）。
4. `score.gcsScore` 顶层 `total` 是否存在（现已回退子对象，两路都读）。
5. 检验明细两集合（当前切片 + 日期快照）是否为同一采集管道、快照更新节奏；
   `resultStatus` 取值全集与有效状态判定。
6. 只读账号是否具备 `listCollections` 权限（集合存在性检查）；无权限时
   `sources[].collectionCheck=unknown`，不影响取数。
7. 升压药实际给药剂量/时序、呼吸支持权威来源、24h 尿量完整窗（M6）；
   补液 `actualInfusedMl` 实际执行量字段（现恒缺失，达标不可达，口径不变）。
8. ICU-05 患者级 Bundle 真实返回与 `pending_review` 单列口径（M14，属质控分母，
   患者级接口 status 为候选判定状态，不含 pending_review）。

## 不变口径

ICU-05 严格分母、K1 窗口 `[max(T0-2h,入院),T0+1h]` 最高乳酸 ≥2、补液只认
`actualInfusedMl`（缺失≠0）、MAP/确认门控分叉保留待对账——本轮均未改动。
缺失≠正常：SOFA 子项缺失保持 partial/不可评估，不补 0。
