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

- 凝血：无血栓、血小板、凝血过程模型，整项缺失。当前以血管结构 + 脾作示意并在界面注明
  「血管结构示意；无独立血栓模型」，禁止理解为血栓展示。后续如引入血栓模型须单独审核授权。
- 呼吸：肺叶（5 叶）、左右主支气管分开（bronchi 为合并 mesh）、段支气管、胸膜。注意上游 BodyParts3D 无肺实质表面，lung_l/lung_r 呈支气管树形态（非实体肺），界面所见即模型原貌；如需实体肺叶可另行引入 Human Reference Atlas 肺叶模型（CC BY 4.0）并做对位审核，未做前不伪造。
- 循环：肺动脉/肺静脉分开（pulmonary_vessels 合并）、心腔/瓣膜/心肌分层、具名外周动静脉。
- 肾脏：肾动脉、肾静脉（埋在腹部区域血管合并 mesh 中，不单独高亮以免误导）、肾盂/皮质/髓质、尿道。
- 肝脏：肝动脉、门静脉、肝静脉（同上）、肝段/肝叶、独立胆管。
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
