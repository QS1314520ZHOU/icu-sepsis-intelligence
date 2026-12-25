# 六大临床系统 3D 人体解剖升级

把多器官风险面板的 SVG 人体定位图升级为真实 3D 解剖模型。业务不变：后端 API、六系统
风险计算、证据结构、专项评估、人工复核全部未动；3D 只做可视化与交互，状态来自后端
`GET /patients/{id}/deterioration` 的 `organs[].status`。

## 模型资源（本地化、离线）

- 来源：npm `open-anatomy-3d@0.1.0`（https://github.com/MervinR07/open-anatomy-3d），锁版本不跟随 latest。
- 文件随项目部署于 `frontend/public/assets/anatomy/`，运行时从本地相对路径
  `assets/anatomy/anatomy-male.glb` / `anatomy-female.glb` / `catalog.json` 加载，
  不访问 GitHub、jsDelivr 或任何 CDN；Three.js/GLTFLoader/OrbitControls/MeshoptDecoder
  均为本地 npm 依赖打包（动态 import 分 chunk），无 importmap、无外部字体/纹理
  （GLB 无材质无贴图，颜色按 catalog 建议色渲染时赋予）。
- 原始文件未修改。版本、体积、SHA256、署名见同目录 `manifest.json`；
  授权文件 `LICENSE-MODELS.md`、`ATTRIBUTION.md` 随模型一同入仓。
- 许可证：模型与 catalog 为 CC BY 4.0，界面底部保留署名：
  Anatomy: BodyParts3D © The Database Center for Life Science (CC BY 4.0);
  female organs: Human Reference Atlas 3D Reference Organs, HuBMAP (CC BY 4.0);
  female body: MakeHuman (CC0). Modified by open-anatomy-3d, CC BY 4.0.
- 上游风险提示：BodyParts3D 旧 OBJ 文件头仍写 CC BY-SA 2.1 Japan，open-anatomy-3d
  依据其 2025-02-27 数据集 README 的 CC BY 4.0 条款采用；院方法务严格时需复核上游现行条款。
- 模型仅用于医学可视化与教育展示，不作为诊断工具；器官高亮不代表病情严重程度，
  临床状态以右侧证据与状态文案为准。女性模型为 MakeHuman 体表 + BodyParts3D 解剖拟合，
  解剖位置精度有限。

| 文件 | 体积 | SHA256 |
|---|---|---|
| anatomy-male.glb | 7,614,076 B | `25248bef02f0ca43eedbd25231f8b6f9681865a57016f9d5e352d407407336c7` |
| anatomy-female.glb | 8,134,732 B | `2eee011f8cb7a189af0757f5e287754e84276dd084faeb2daca45572942f4ce2` |
| catalog.json | 23,585 B | `485cbdca2d5bdb19fc233151672780996394e956da75442a50f79cd593d03657` |

模型为 glTF 2.0 + `EXT_meshopt_compression` + `KHR_mesh_quantization`，
男 128 / 女 133 个独立命名 mesh，约 103–117 万三角面，米制 Y-up。

## 六系统 Mesh 映射表（已逐一核验真实节点名）

映射唯一维护在 `frontend/src/anatomy/anatomy-structure-registry.ts`，组件内不散落硬编码。

| 系统 | Mesh |
|---|---|
| 呼吸 respiratory | lung_l、lung_r、trachea、bronchi、larynx、diaphragm |
| 循环 circulatory | heart、aorta、pulmonary_vessels、vena_cava_superior、vena_cava_inferior、coronary_arteries、carotid_l、carotid_r |
| 肾脏 renal | kidney_l、kidney_r、ureter_l、ureter_r、bladder |
| 凝血 coagulation | aorta、arteries_thorax、arteries_abdomen、veins_thorax、veins_abdomen、spleen（血管结构示意，见缺失清单） |
| 肝脏 hepatic | liver、gallbladder |
| 神经 neurologic | brain、cerebellum、brainstem、spinal_cord、cranial_nerves |

图层（GLB 分组节点）：skin / muscles / skeleton / organs / vessels / nerves，可独立显隐。

### 缺失结构清单（模型中不存在，未伪造）

- 凝血：无授权明确的现成血栓/血小板过程模型（第二轮已排查，见下）；全身视图以血管 + 脾
  定位，局部为程序化机制示意并常驻标注「非真实患者解剖」，禁止理解为患者血栓展示。
- 呼吸：左右主支气管分开（bronchi 为合并 mesh）、段支气管、胸膜。肺实质五叶已于第二轮
  补齐（HRA lung v1.4）；lung_l/lung_r 仍为 BodyParts3D 支气管树形态，与肺叶叠加显示。
- 循环：肺动脉/肺静脉分开（pulmonary_vessels 合并）、心腔/瓣膜/心肌分层、具名外周动静脉。
- 肾脏：肾盂/皮质/髓质、尿道。左右肾动/静脉已于第二轮补齐（BodyParts3D 独立元素）。
- 肝脏：肝段/肝叶、独立胆管。门静脉、肝动脉、肝静脉已于第二轮补齐。
- 神经：周围神经/脊神经（nerves 层仅 spinal_cord + cranial_nerves）、大脑半球/脑叶/脑室。

## 临床状态映射

后端状态三值与颜色明确对应（`STATUS_HIGHLIGHT`）：

- `review_required` 需复核：橙色高亮；
- `no_observed_trigger` 未触发：选中系统时 muted 绿高亮（语义是未触发，不是「正常」）；
- `unknown` 资料不足：去饱和中性灰，绝不显示为正常；未知状态一律按 unknown 处理。

点击左侧系统或 3D 器官（Raycaster 真实 Mesh 拾取）双向同步右侧证据；
再次点击器官取消选择。性别由宿主 postMessage 透传（embed → sepsis-panel →
deterioration-panel → viewer），女加载女性模型，其余（含未知）加载男性模型作示意。

## 交互与性能

- 旋转/缩放/平移（OrbitControls）、正/背/左/右视图、恢复默认、显示全部/仅当前系统、
  隐藏/恢复器官、皮肤/肌肉/骨骼/内脏/血管/神经图层开关、皮肤透明度、剖切平面开关与位置。
- Three.js 动态 import 懒加载：首屏 initial 包 440.50 kB（升级前约 436 kB，+4 kB），
  Three.js 独立懒 chunk 约 755 kB（gzip 约 157 kB），仅打开多器官面板时加载。
- GLB 异步加载带进度；字节按 URL 缓存，同性别跨患者不重复下载；像素比上限 2；
  按需渲染（无常驻 RAF）；组件销毁释放 geometry/material/renderer 与 WebGL 上下文。
- 加载失败（404/解析失败/WebGL 不可用/context lost）自动降级回原 SVG 人体图并显示
  失败提示，临床数据与证据不受影响，不以假模型代替。

## 离线验收

方法：`frontend` 构建产物由本地静态服务器托管，Playwright 路由拦截全部非 127.0.0.1
请求并记录（模拟完全断网），打开模拟数据演示页 `/anatomy-demo` 执行六系统切换、
图层/仅当前系统/剖切、器官点击、男女模型切换、刷新重验。脚本：`tests/anatomy-offline.cjs`。
另对构建产物全量扫描外部 URL。结果见下方验收记录（随提交更新）。

既有外部请求核查：前端源码与构建产物中无运行时外部 URL（仅 SVG 命名空间与
Angular 错误文档链接字符串，不发起请求）；AI 辅助走后端院内接口配置，不由前端直连外网，
与本次 3D 功能无关。

## 验收记录（2026-12-25）

- 构建：`npm run build` 通过，initial 440.50 kB（gzip 112.43 kB），Three.js 懒 chunk
  754.95 kB（gzip 157.12 kB）；TypeScript `tsc --noEmit` 通过。
- 单元测试：`npm test` 125/125 通过（原 119 + 新增 anatomy registry 6），未删除/放宽任何断言。
- 离线浏览器验收：`node tests/anatomy-offline.cjs`（本地静态服务 + Playwright 路由拦截
  全部非本地请求模拟断网，模拟数据演示页）：模型加载约 4.8 s（无头软件渲染环境，
  真机 GPU 更快）；六系统切换、隐藏皮肤、仅当前系统、剖切、点击心脏拾取
  （「已选：心脏」）、女性模型切换、刷新重验全部正常；**外部请求 0**，
  本地请求仅构建 chunk 与 `assets/anatomy/*.glb`、`catalog.json`；控制台无错误。
- 构建产物外部 URL 扫描：仅 SVG 命名空间与 Angular 错误文档链接字符串，无运行时外部请求。
- 截图（模拟数据）：`docs/screenshots/80-anatomy3d-circulatory.png`（循环）、
  `81-anatomy3d-respiratory.png`（呼吸）、`82-anatomy3d-only-system.png`（仅当前系统）、
  `83-anatomy3d-clipping.png`（剖切）、`84-anatomy3d-picked.png`（器官拾取）、
  `85-anatomy3d-female.png`（女性模型）。
- 未完成/未验：凝血血栓模型缺失（见缺失清单）；实体肺叶缺失（见上）；后端未改未跑
  后端测试；宿主 iframe 内真机视觉与病区终端 GPU 性能待现场验收；既有 E2E
  （tests/e2e.cjs 等）需后端演示环境，本次未跑，已由离线验收脚本覆盖 3D 关键路径。

## 第二轮补全（2026-12-25）：肺实质、肝肾血管、凝血机制示意

在第一轮 Viewer 基础上补齐缺失结构；不重写 Viewer、不改点击机制/临床接口/风险规则，
SVG 降级与离线要求不变。新增模型清单（来源/授权/SHA256/网格/坐标/对位）以
`frontend/public/assets/anatomy/manifest.json` 的 `supplements` 为准，构建脚本
`tools/build-anatomy-supplements.py` 可复现派生过程。

### 肺实质（HRA lung v1.4，CC BY 4.0）

- 授权核实：HRA 门户条款原文 "All HRA 3D reference objects are released under
  Attribution 4.0 International (CC BY 4.0)"，适用全部 3D reference objects，无 NC/ND/SA；
  义务为署名 + 注明改动，界面署名行与 ATTRIBUTION.md 已更新。
- 原始文件：男 `3d-vh-m-lung.glb` 10,942,332 B（SHA256 `bba95516…903d`）、
  女 `3d-vh-f-lung.glb` 23,255,188 B（`101f48ec…f71`），免注册下载实测。
  左右肺独立、五肺叶为独立子树（叶下为肺段 mesh，带 UBERON crosswalk）。
- 派生：只取肺叶子树（气管支气管树不取，保留现有 bronchi），肺段按叶合并
  （仅索引偏移，顶点原样），得 `lung-parenchyma-male.glb` 492,392 B /
  `lung-parenchyma-female.glb` 919,084 B，7 个 mesh（五叶 + 左右肺门），
  男 27 个源 mesh/约 1.9 万三角、女 27 个/约 3.7 万三角。原始大文件不随仓分发，
  几何未修改，来源与哈希记录在 manifest。
- 对位：HRA 与现有人体同向（米/Y-up/+X 左/+Z 前）但原点不同。男肺原始范围
  x[-0.125,0.134] y[0.386,0.615] z[-0.092,0.097]，均匀缩放 0.95 + 平移
  (0.0007, 0.8495, -0.0039)，肺尖对齐现有支气管树顶（y≈1.434）、中心对齐胸廓；
  女肺原始 x[-0.131,0.121] y[0.367,0.590] z[-0.156,-0.004]，缩放 0.92 + 平移
  (0.0076, 0.7848, 0.0686)。包围盒与截图双重核对（86/91）：肺叶包绕支气管树，
  与气管、膈肌空间关系正常；两具身体胸廓形状不同，心切迹贴合为近似，已如实标注。
  肺叶基础不透明度 0.9，可见内部支气管树；点击肺叶同步呼吸系统证据。

### 肝/肾血管（BodyParts3D 4.0 独立元素，CC BY 4.0）

- 授权核实：现行条款页（2025-02-27 更新）原文 "The license for this database is
  specified in the Creative Commons Attribution 4.0 International"，指定署名句已入
  ATTRIBUTION.md；目标 OBJ 文件头已指向现行条款页，旧 CC BY-SA 2.1 头不存在。
  BodyParts3D 全量亦无肺实质（左右肺概念 280 个元素均为支气管树+肺动脉段支），
  故肺走 HRA、血管走 BodyParts3D。Z-Anatomy 因 CC BY-SA 传导 + 内含 CC BY-NC
  组件（肾脏/内耳）且现行许可指向外部文档，放弃并记录。
- 元素：门静脉 FJ1853（FMA50735）+ 左/右门静脉 FJ1893/FJ1913；肝动脉
  FJ3078（肝总动脉）+ FJ3081（肝固有动脉）；肝静脉 FJ2416 右/FJ2414 中/FJ2415 左
  合并为 hepatic_veins；左肾动脉 FJ2046、右肾动脉 FJ2038、左肾静脉 FJ3477、
  右肾静脉 FJ3577。各文件 SHA256 见 manifest。派生 `hepatic-renal-vessels.glb`
  459,252 B、7 个 mesh，顶点/法线以原始毫米坐标原样存储。
- 对位（男）：与基础模型同源，确定性变换
  world=(x/1000+0.0006, z/1000+0.078, -y/1000-0.101)，以左右肾 OBJ 与基础 GLB
  肾包围盒反推、六面偏差 ≤0.6mm。变换后门静脉 x[-0.101,0.057] y[1.140,1.236]、
  肝静脉 y[1.174,1.244] 均落入肝包围盒，肾动/静脉达肾门（截图 87/88/92 核对）。
- 对位（女）：无同源女体元素，以肝包围盒仿射（s=0.847/0.716/0.748）与双肾
  包围盒均匀 0.76 近似映射，变换后血管仍落入肝/肾门范围；属近似对位，已标注，
  精度不及男体同源变换。
- 基础模型合并血管 mesh 中仍含这些血管的几何，补充 mesh 以 polygonOffset
  避免共面闪烁；选中肝/肾系统时补充血管按状态高亮、可点击同步证据。

### 凝血机制示意（程序化构建，非真实解剖）

- 排查结论：权威开放库（BodyParts3D/HRA/Z-Anatomy/NIH 3D）只有正常血管外形；
  内容对口的 Sketchfab 血栓/斑块模型为付费 Standard License 且禁止再分发；
  CC BY 单个血小板/红细胞需登录下载且只是孤立细胞；标 CC0 的血管横截面为
  AI 文生 3D（硬约束排除）。故按任务书采用经形态学审核的机制示意模型。
- 实现：独立组件 `coagulation-mechanism-viewer.ts` + 纯逻辑
  `coagulation-mechanism-model.ts`；凝血系统内「全身血管定位 / 局部机制示意」
  切换，默认全身。机制视图含血管壁三层（内膜/中膜/外膜，270° 剖切窗）、
  内皮损伤斑、血小板黏附聚集（260）、纤维蛋白网（140 丝）、红细胞 trapped（90）、
  偏心附壁血栓、血流粒子（420，抛物线剖面/绕行/下游流量因子定性示意）；
  四阶段（正常→黏附→聚集纤维蛋白→血栓狭窄）+ 0–90% 狭窄滑杆，直径/面积双口径。
- 医学安全：常驻标注「凝血机制示意 · 非真实患者解剖」及细胞示意比例说明；
  默认正常阶段，组件无患者状态输入，绝不由患者凝血状态驱动狭窄程度；
  形态学依据 OpenStax Anatomy and Physiology 18.5 Hemostasis 与血管壁三层
  标准描述（小动脉/微动脉对象、动脉型血栓以血小板/纤维蛋白为主）。
- 动画纪律：RAF 仅播放中 + 可见时运行，prefers-reduced-motion 默认暂停，
  销毁释放全部 GPU 资源；纯程序化几何零外部资产，天然离线。

### 第二轮验收记录（2026-12-25）

- 构建：`ng build` 通过，initial 440.50 kB 不变（补充模型为本地静态文件，
  机制组件随懒 chunk）；`tsc --noEmit` 通过。
- 单元测试：131/131（原 125 + registry 补充映射/对位 2 + 凝血机制纯逻辑 4），
  未删除/放宽断言（凝血 note 断言按新文案更新为机制示意标注检查）。
- 离线验收：`node tests/anatomy-offline.cjs` 扩展覆盖肺叶/肝血管/肾血管/
  隐藏肝脏显露血管/凝血机制两阶段/女性肺叶；断网拦截下外部请求 0，
  补充模型三文件均从本地加载，机制示意标注存在，控制台无错误。
- 截图（模拟数据）：86 肺叶、87 肝血管、88 肾血管、89 凝血机制（正常）、
  90 凝血机制（血栓狭窄）、91 女性肺叶、92 隐藏肝脏后肝血管。
- 性能：新增静态文件共约 1.87 MB（男 +0.95 MB、女 +1.38 MB 按性别加载），
  无头软件渲染首屏加载约 8.7 s（含基础模型，真机 GPU 更快）。
- 未完成/近似：女体肝肾血管为仿射近似对位（非同源）；肺叶与胸廓贴合为
  缩放平移近似（不同身体）；凝血无真实血栓模型，机制示意不冒充；
  肝段/肺段级独立显示、周围神经等仍缺（见缺失清单）；
  宿主 iframe 真机视觉与病区终端性能待现场验收。

### 宿主实机反馈修复（2026-12-25）

- 画布缩小：多器官面板左列六系统卡纵向等高、画布列收窄至 600px、
  画布高 480px、相机距离 3.0（人体高约占画布 88%），工具条合并为
  紧凑两行，面板一屏内看全；窄屏卡片改 2 列。
- 神经「仅当前系统」空白根因：该模式下切换系统未重新取景，相机停留在
  上一器官近景、新系统结构在画外。已改为切换系统自动按包围盒取景
  （距离按 FOV/宽高比计算），六系统逐个截图验证（94-*）。
- 状态颜色全系统生效：需复核橙、未触发 muted 绿、资料不足中性灰，
  不再只对选中系统着色（选中加强）；系统卡同步状态色边与状态字色（93）。
- 资料不足文案区分：有当前依据 / 有最新记录未纳入当前判断 /
  来源读取失败 / 无可用观测记录；来源失败时标题明示暂不可评估，
  不伪装成无数据。器官状态口径不变（后端计算未改）：肾/凝血/肝的
  CREA/PLT/TBIL 不在脓毒症评估证据白名单内，只能经 AKI/专项候选
  升为需复核、无候选时保持资料不足，不显示未触发绿。
- 署名呈现：英文署名长句不再常驻面板，收进右下「模型来源」按钮弹层
  （完整署名 + 仅用于医学可视化、不作为诊断依据）；docs、manifest、
  LICENSE/ATTRIBUTION 文件署名原样保留。
- 字号/字重：全局 h1/h2/h3 与 strong/b/th 重置到定版档位
  （分区标题 14px/600、字重最高 600），此前无组件样式的标题吃
  浏览器默认 18px/700；Bundle 时间线节点按钮修复 display 挤压
  （节点正圆、标签居中换行不重叠，95 截图 + 脚本断言）。
