# ICU-05 感染性休克 Bundle 时间轴（v6）

规则来源：`icu-quality-dashboard` 中科室主任的《ICU-05 感染性休克 Bundle 自动判定 · 需求文档 v3》及 `scoring/bundle_engine.py`。
本项目只读取源库，不写 SmartCare / DataCenter；结果为质控规则自动判定，不是诊断，未做临床验证。

## 接口
`GET /api/v1/patients/{id}/icu05-bundle`（与 sepsis-assessment 相同的嵌入患者授权）。
演示数据源或读取失败时 `available=false`，前端退回原“1 小时集束化”核对清单，不显示“未达标”。

## 取数（只读）
| 项 | 来源 | 说明 |
|---|---|---|
| T0 | DataCenter.VI_ICU_ZYYZ（pid=hisPid） | 入科后第一条医嘱 orderTime |
| 乳酸、P/F | SmartCare.bGATemp（mrn） | bedsides code=param_bg_Lac / param_bg_P/Fratio，valid=valid，fVal |
| GCS | SmartCare.score gcsScore total；无则 bedside param_score_gcs_obs（E?V?M?） | 窗口最低值 |
| MAP | SmartCare.bedside param_ibp_m + param_nibp_m | 混合取最低，标注通道 |
| 升压药 / 抗菌药 / 补液 | SmartCare.drugExe（pid） | startTime、drugList.name/liquidAmount、drugActionList |
| 药品字典 | SmartCare.configDrug classification | 血管活性（排除氯化钾、氯化钠、胺碘酮误分类）、抗菌类 |
| 血培养 / 送检 | DataCenter.VI_ICU_ZYYZ orderName | B2 用 reviewTime；I3 用 orderTime |

## 判定（三态：是 / 否 / —；— 不按否计）
- 门控窗口 T0-24h ~ T0+6h（不早于入院时间）。器官 S1 P/F<300、S2 GCS<13、S3 MAP<65、S4 升压药；感染 I1 诊断关键词（否定/疑似/既往语境排除）、I2 抗菌药执行、I3 病原学送检。
- 休克（SHOCK_RULE=s3）：需要升压药，或 乳酸≥2 且 MAP<65。T0 前开始的升压药须有执行动作且未见 stop/pause/cancel；无动作记录 = 未知。
- 休克成立但无感染证据 → “疑似，待复核感染证据”。
- 1h / 3h / 6h 独立：A1 乳酸测定；B1 抗菌药执行（窗口内首次）；B2 血培养（窗口内首次）；B3 = 门控起点以来首剂抗菌药不早于首次血培养；C1 MAP<65、C2 乳酸≥4 为触发项；C3 1h 有晶体/胶体执行，3h/6h 累计≥1500 ml（排除含药载体及<100 ml 小袋）。第三步仅在触发时要求 C3。6h 另需 1h 后复测乳酸，缺则结果为“—”。
- 床旁实时补充：时窗未到截止时间显示“剩 xx”，未完成项显示“待”，不判未达标。

## 可配置
`app.icu05.blood-culture-keywords`（默认 `血培养`；看板后来放宽为 `痰培养,尿培养,血培养`）
`app.icu05.culture-time-field`（默认 `reviewTime`，可改 `orderTime`）

## 尚未接入
三层人工覆盖、感染部位落库、NE 剂量（μg/kg/min）、体重 30 ml/kg、SOFA-2。

## 进分母判定（2026-12-30 定版，规则版本 ICU-05 v3-local-diagnosis-entry-20261230）
整套判定，不是只看诊断字面：诊断入口 + 休克信号 + 感染证据 + 器官功能障碍，五关全过才进正式分母。
1. 诊断入口：脓毒性休克/感染性休克等明确休克诊断直接进候选（高度可能）；脓毒血症/脓毒症/败血症须再叠加休克信号（较可能）；肺炎等部位感染单独不够，只是感染证据。否定（排除脓毒症）、待排、既往不算入口；诊断冲突（肯定与否定并存）待复核、不进分母。
2. 休克信号：用升压药，或乳酸≥2 且 MAP≤65（本地 MAP 阈值沿用 ≤65，非 <70）。
3. 感染证据 I1/I2/I3 任一，且诊断里确有感染依据（I1 硬门槛）。
4. 器官功能障碍 S1–S4 任一。
5. 正式分母再卡：入院 24h 内进 ICU 等纳入条件、未人工排除。文献口径：分母=感染性休克相关病例总数，分子=Bundle 全部窗口完成；完成情况未知（unknown/in_progress 且无 not_met）进分母、不进分子并单列 unknownCompletion，待复核（pending）单独列、不进分母。分项自洽：formalCompleted+formalIncomplete+unknownCompletion=strictDenominator=denominator=candidateDenominator；窗口/指标率统计范围随分母（含未知病例），rate 分母仍为 met+notMet。
与旧口径差异：旧为 K1（乳酸≥2）且 K2（升压药）两者都要、无诊断分层；现升压药单独、或乳酸高+血压低均可构成休克信号，但无脓毒症/休克诊断入口（如只有肺炎）不再进分母。
