/**
 * 凝血机制示意的纯逻辑层：阶段定义、狭窄口径换算、流量因子与
 * 血小板 / 红细胞 / 纤维蛋白 / 血流粒子的确定性分布生成。
 *
 * 医学安全红线：本文件只描述通用机制示意，不接收、不推导任何患者
 * 状态；示意形态绝不随患者凝血指标变化，不得作为诊断依据。
 * 全部为程序化几何参数（无外部模型资产），细胞大小为示意比例。
 *
 * 坐标系（归一化单位）：血管轴沿 X，管腔半径 R=0.50，血栓位于
 * 管腔底部（-Y 侧）偏心附壁隆起。狭窄直径率 s 定义为隆起高度
 * h 占管腔直径 2R 的比例（h = s × 2R），与临床造影的直径狭窄率
 * 口径对应但仅为示意等效值。
 *
 * 本文件不 import three / angular，可被 node --experimental-strip-types
 * 直接加载测试。
 */

/** 血管段长度（沿 X） */
export const VESSEL_LENGTH = 3.2;
/** 管腔半径 R */
export const LUMEN_RADIUS = 0.5;
/** 血栓隆起沿 X 的长度 */
export const THROMBUS_LENGTH = 1.1;
/** 血栓隆起沿 Z 的宽度 */
export const THROMBUS_WIDTH = 0.75;
/**
 * 内容物（血小板 / 红细胞 / 纤维蛋白）按此狭窄率下的隆起高度排布，
 * 并以 appearAt 阈值随 s 增大逐批显现，形成生长感。
 */
export const THROMBUS_REFERENCE_STENOSIS = 0.75;
/** 狭窄滑杆上限 */
export const MAX_STENOSIS = 0.9;

export const PLATELET_COUNT = 260;
export const RED_BLOOD_CELL_COUNT = 90;
export const FIBRIN_STRAND_COUNT = 140;
export const FLOW_PARTICLE_COUNT = 420;

/** 低饱和配色（与宿主宝蓝 #1e6fd9 协调） */
export const COAG_COLORS = {
  intima: '#d9a7a0',
  media: '#b87a72',
  adventitia: '#cbb9a8',
  injury: '#a85d52',
  thrombus: '#c9a29a',
  platelet: '#e3c878',
  redBloodCell: '#b84a42',
  fibrin: '#efe6d8',
  flow: '#1e6fd9',
} as const;

/** 血管壁三层（半径区间，内膜最薄、中膜最厚） */
export const WALL_LAYERS = [
  { key: 'intima', label: '内膜', innerRadius: 0.5, outerRadius: 0.54, color: COAG_COLORS.intima },
  { key: 'media', label: '中膜', innerRadius: 0.54, outerRadius: 0.68, color: COAG_COLORS.media },
  { key: 'adventitia', label: '外膜', innerRadius: 0.68, outerRadius: 0.78, color: COAG_COLORS.adventitia },
] as const;

export type WallLayerKey = (typeof WALL_LAYERS)[number]['key'];

/** HTML 图例（色块 + 名称） */
export const COAG_LEGEND = [
  { key: 'intima', label: '内膜', color: COAG_COLORS.intima },
  { key: 'media', label: '中膜', color: COAG_COLORS.media },
  { key: 'adventitia', label: '外膜', color: COAG_COLORS.adventitia },
  { key: 'platelet', label: '血小板', color: COAG_COLORS.platelet },
  { key: 'redBloodCell', label: '红细胞', color: COAG_COLORS.redBloodCell },
  { key: 'fibrin', label: '纤维蛋白', color: COAG_COLORS.fibrin },
  { key: 'thrombus', label: '血栓', color: COAG_COLORS.thrombus },
] as const;

export type CoagStageKey = 'normal' | 'injury' | 'aggregation' | 'stenosis';

export interface CoagStage {
  key: CoagStageKey;
  label: string;
  /** 该阶段对应的直径狭窄率 s（0–0.9） */
  stenosis: number;
  description: string;
}

/** 四个机制阶段（默认阶段①正常血管，s=0 且无损伤斑） */
export const COAG_STAGES: readonly CoagStage[] = [
  {
    key: 'normal',
    label: '正常血管',
    stenosis: 0,
    description: '内皮完整、管腔通畅，血流呈层流：中心流速快、近壁慢。',
  },
  {
    key: 'injury',
    label: '内皮损伤·血小板黏附',
    stenosis: 0.08,
    description: '内皮损伤暴露内皮下基质，血小板黏附于损伤面并活化伸出伪足。',
  },
  {
    key: 'aggregation',
    label: '血小板聚集·纤维蛋白网形成',
    stenosis: 0.45,
    description: '血小板聚集隆起，纤维蛋白网形成并网罗红细胞，血栓逐步长大。',
  },
  {
    key: 'stenosis',
    label: '血栓致管腔狭窄',
    stenosis: 0.75,
    description: '血栓致管腔明显狭窄，下游血流量定性下降（示意，非血流动力学计算）。',
  },
];

/** 将狭窄率钳制到滑杆范围 [0, 0.9]；非有限数按 0 处理 */
export function clampStenosis(stenosis: number): number {
  if (!Number.isFinite(stenosis)) return 0;
  return Math.min(MAX_STENOSIS, Math.max(0, stenosis));
}

/**
 * 面积狭窄率：按残余管腔为同心圆的等效口径，
 * area = 1 − (1 − s)²。偏心血栓的真实截面与此不同，仅作口径对照示意。
 * 例：直径狭窄 50% ≈ 面积狭窄 75%。
 */
export function areaStenosis(diameterStenosis: number): number {
  const s = clampStenosis(diameterStenosis);
  return 1 - (1 - s) * (1 - s);
}

/** 面积狭窄率反推等效直径狭窄率：s = 1 − √(1 − area) */
export function diameterStenosisFromArea(area: number): number {
  const a = Math.min(1, Math.max(0, Number.isFinite(area) ? area : 0));
  return 1 - Math.sqrt(1 - a);
}

/** 血栓隆起高度 h = s × 2R */
export function thrombusHeight(stenosis: number): number {
  return clampStenosis(stenosis) * 2 * LUMEN_RADIUS;
}

/**
 * 下游流量因子 Q(s) = 1 − 0.85 × 面积狭窄率。
 * 定性示意：狭窄越重下游流速越低；不是血流动力学模型，
 * 不得用于推断任何患者的实际血流。
 */
export function flowFactor(stenosis: number): number {
  return 1 - 0.85 * areaStenosis(stenosis);
}

/**
 * 下游血流粒子可见密度（定性）：s≤0.6 全密度，之后递减，
 * s≥0.85 稀疏近停滞，s=0.9 约 15%。
 */
export function downstreamDensity(stenosis: number): number {
  const s = clampStenosis(stenosis);
  if (s <= 0.6) return 1;
  return Math.max(0.12, 1 - ((s - 0.6) / 0.3) * 0.85);
}

/** 层流抛物线速度剖面：中心 1、近壁趋 0（radialFraction 为 r/R） */
export function parabolicSpeed(radialFraction: number): number {
  const r = Math.min(1, Math.max(0, radialFraction));
  return 1 - r * r;
}

/**
 * 固定种子伪随机（mulberry32）：同种子同序列，保证示意图
 * 每次打开形态一致、可复现测试。返回 [0,1) 均匀分布。
 */
export function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** seededRandom 为 mulberry32 的别名 */
export const seededRandom = mulberry32;

export interface Vec3 {
  x: number;
  y: number;
  z: number;
}

/** 管腔底部内壁在给定 z 处的 y（圆截面下半部） */
export function wallYAt(z: number): number {
  const zz = Math.min(LUMEN_RADIUS, Math.abs(z));
  return -Math.sqrt(LUMEN_RADIUS * LUMEN_RADIUS - zz * zz);
}

/**
 * 血栓隆起表面在 (x,z) 处的 y（半椭球剖面）；隆起足迹外返回 -R。
 * 血流粒子据此绕行，避免穿模。
 */
export function thrombusTopY(x: number, z: number, stenosis: number): number {
  const nx = x / (THROMBUS_LENGTH / 2);
  const nz = z / (THROMBUS_WIDTH / 2);
  const q = 1 - nx * nx - nz * nz;
  if (q <= 0) return -LUMEN_RADIUS;
  return -LUMEN_RADIUS + thrombusHeight(stenosis) * Math.sqrt(q);
}

/** 带显现阈值的内容物：s 达到 appearAt 时显现（数组按 appearAt 升序） */
export interface Revealable {
  appearAt: number;
}

/**
 * 当前 s 下应显现的数量（对升序 appearAt 二分）。
 * 渲染层以 InstancedMesh.count / drawRange 截断实现生长感。
 */
export function revealedCount(items: readonly Revealable[], stenosis: number): number {
  const s = clampStenosis(stenosis);
  let lo = 0;
  let hi = items.length;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if (items[mid].appearAt <= s) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

export interface PlateletPlacement extends Revealable {
  position: Vec3;
  /** 欧拉角（弧度） */
  rotation: Vec3;
  scale: number;
  /** true 为活化伪足形态，false 为静息扁椭球 */
  activated: boolean;
}

export interface RedBloodCellPlacement extends Revealable {
  position: Vec3;
  rotation: Vec3;
  scale: number;
}

export interface FibrinStrand extends Revealable {
  /** 折线控制点（两端锚定于血栓边界附近），渲染层拟合为细丝 */
  points: Vec3[];
}

export interface FlowParticleSeed {
  /** 初始 x 位置 */
  x: number;
  /** 径向位置 r/R（0 中心 – 0.92 近壁） */
  radialFraction: number;
  /** 截面方位角（弧度） */
  angle: number;
  /** 下游稀疏化排序秩 [0,1)，小于 downstreamDensity 时可见 */
  rank: number;
  scale: number;
}

const REFERENCE_HEIGHT = thrombusHeight(THROMBUS_REFERENCE_STENOSIS);

/**
 * 在血栓半椭球体内采样一点。t 为高度分数（0 贴损伤面 – 1 顶部），
 * heightBias>1 时分布向底部集中（贴损伤面最密、向管腔递减）。
 */
function sampleThrombusPoint(
  rand: () => number,
  t: number,
  radialScaleX: number,
  radialScaleZ: number,
  wallMargin: number,
): Vec3 {
  const discRadius = Math.sqrt(Math.max(0, 1 - t * t)) * Math.sqrt(rand());
  const angle = rand() * Math.PI * 2;
  const x = Math.cos(angle) * discRadius * (THROMBUS_LENGTH / 2) * radialScaleX;
  const z = Math.sin(angle) * discRadius * (THROMBUS_WIDTH / 2) * radialScaleZ;
  // 底部随管壁曲率抬升，避免内容物埋进血管壁
  const y = Math.max(-LUMEN_RADIUS + t * REFERENCE_HEIGHT, wallYAt(z) + wallMargin);
  return { x, y, z };
}

function randomRotation(rand: () => number): Vec3 {
  return { x: rand() * Math.PI * 2, y: rand() * Math.PI * 2, z: rand() * Math.PI * 2 };
}

/**
 * 血小板分布：约三成为损伤面黏附层（s≈0.08 阶段即显现，活化为主、
 * 贴壁取向），其余为聚集区（贴损伤面最密、向管腔递减，越靠近
 * 损伤面活化比例越高）。结果按 appearAt 升序。
 */
export function generatePlatelets(
  count: number = PLATELET_COUNT,
  seed = 20261225,
): PlateletPlacement[] {
  const rand = mulberry32(seed);
  const items: PlateletPlacement[] = [];
  for (let i = 0; i < count; i++) {
    if (rand() < 0.3) {
      // 黏附层：沿损伤斑（略大于血栓足迹）贴内壁分布
      const x = (rand() + rand() - 1) * 0.78;
      const z = (rand() + rand() - 1) * 0.36;
      items.push({
        position: { x, y: wallYAt(z) + 0.025 + rand() * 0.02, z },
        // 扁平面贴合管壁：绕 X 轴倾斜与壁面切线一致
        rotation: { x: Math.asin(z / LUMEN_RADIUS), y: rand() * Math.PI * 2, z: (rand() - 0.5) * 0.3 },
        scale: 0.85 + rand() * 0.3,
        activated: rand() < 0.85,
        appearAt: 0.015 + rand() * 0.06,
      });
    } else {
      const t = Math.pow(rand(), 1.7);
      items.push({
        position: sampleThrombusPoint(rand, t, 0.94, 0.88, 0.03),
        rotation: randomRotation(rand),
        scale: 0.85 + rand() * 0.3,
        activated: rand() < 0.92 - 0.45 * t,
        appearAt: Math.min(0.78, Math.max(0.04, 0.05 + t * 0.68 + (rand() - 0.5) * 0.03)),
      });
    }
  }
  return items.sort((a, b) => a.appearAt - b.appearAt);
}

/** 红细胞分布：随机姿态 trapped 于血栓内，聚集形成后逐批显现 */
export function generateRedBloodCells(
  count: number = RED_BLOOD_CELL_COUNT,
  seed = 20261226,
): RedBloodCellPlacement[] {
  const rand = mulberry32(seed);
  const items: RedBloodCellPlacement[] = [];
  for (let i = 0; i < count; i++) {
    const t = 0.08 + 0.85 * Math.pow(rand(), 1.25);
    items.push({
      position: sampleThrombusPoint(rand, t, 0.9, 0.82, 0.055),
      rotation: randomRotation(rand),
      scale: 0.9 + rand() * 0.2,
      appearAt: Math.min(0.8, 0.14 + t * 0.58 + (rand() - 0.5) * 0.03),
    });
  }
  return items.sort((a, b) => a.appearAt - b.appearAt);
}

/** 将点沿椭球归一化方向推到边界附近（纤维蛋白端点锚定） */
function anchorToThrombusBoundary(p: Vec3, rand: () => number): Vec3 {
  let nx = p.x / (THROMBUS_LENGTH / 2);
  let ny = (p.y + LUMEN_RADIUS) / REFERENCE_HEIGHT;
  let nz = p.z / (THROMBUS_WIDTH / 2);
  let q = Math.hypot(nx, ny, nz);
  if (q < 0.3) {
    // 太靠近中心时任取方向锚定
    const a = rand() * Math.PI * 2;
    nx = Math.cos(a);
    ny = 0.4 + rand() * 0.4;
    nz = Math.sin(a);
    q = Math.hypot(nx, ny, nz);
  }
  const k = 0.97 / q;
  const z = nz * k * (THROMBUS_WIDTH / 2);
  return {
    x: nx * k * (THROMBUS_LENGTH / 2),
    y: Math.max(-LUMEN_RADIUS + ny * k * REFERENCE_HEIGHT, wallYAt(z) + 0.02),
    z,
  };
}

/**
 * 纤维蛋白网：每条细丝在血栓椭球体内随机游走，两端锚定于边界，
 * appearAt 均匀铺开以便随 s 分批显现。结果按 appearAt 升序。
 */
export function generateFibrinStrands(
  count: number = FIBRIN_STRAND_COUNT,
  seed = 20261227,
): FibrinStrand[] {
  const rand = mulberry32(seed);
  const items: FibrinStrand[] = [];
  for (let i = 0; i < count; i++) {
    const t = Math.pow(rand(), 1.2);
    let p = sampleThrombusPoint(rand, t, 0.92, 0.85, 0.03);
    const walk: Vec3[] = [{ ...p }];
    // 随机游走方向（带持续性，避免折线抖动过碎）
    let dir = { x: rand() - 0.5, y: (rand() - 0.5) * 0.6, z: rand() - 0.5 };
    for (let step = 0; step < 4; step++) {
      dir = {
        x: dir.x + (rand() - 0.5) * 0.9,
        y: dir.y + (rand() - 0.5) * 0.55,
        z: dir.z + (rand() - 0.5) * 0.9,
      };
      const len = Math.hypot(dir.x, dir.y, dir.z) || 1;
      const stepLen = 0.1 + rand() * 0.07;
      p = {
        x: p.x + (dir.x / len) * stepLen,
        y: p.y + (dir.y / len) * stepLen,
        z: p.z + (dir.z / len) * stepLen,
      };
      // 超出椭球（归一化半径>0.92）时拉回体内
      const nx = p.x / (THROMBUS_LENGTH / 2);
      const ny = (p.y + LUMEN_RADIUS) / REFERENCE_HEIGHT;
      const nz = p.z / (THROMBUS_WIDTH / 2);
      const q = Math.hypot(nx, ny, nz);
      if (q > 0.92) {
        const k = 0.92 / q;
        p = {
          x: nx * k * (THROMBUS_LENGTH / 2),
          y: -LUMEN_RADIUS + ny * k * REFERENCE_HEIGHT,
          z: nz * k * (THROMBUS_WIDTH / 2),
        };
      }
      p.y = Math.max(p.y, wallYAt(p.z) + 0.025);
      walk.push({ ...p });
    }
    const points = [
      anchorToThrombusBoundary(walk[0], rand),
      ...walk,
      anchorToThrombusBoundary(walk[walk.length - 1], rand),
    ];
    items.push({
      points,
      appearAt: Math.min(0.8, 0.12 + (count > 1 ? i / (count - 1) : 0) * 0.55 + (rand() - 0.5) * 0.02),
    });
  }
  return items.sort((a, b) => a.appearAt - b.appearAt);
}

/** 血流粒子种子：截面内按面积均匀分布，径向位置决定层流速度 */
export function generateFlowParticles(
  count: number = FLOW_PARTICLE_COUNT,
  seed = 20261228,
): FlowParticleSeed[] {
  const rand = mulberry32(seed);
  const items: FlowParticleSeed[] = [];
  for (let i = 0; i < count; i++) {
    items.push({
      x: (rand() * 2 - 1) * (VESSEL_LENGTH / 2),
      radialFraction: Math.sqrt(rand()) * 0.92,
      angle: rand() * Math.PI * 2,
      rank: rand(),
      scale: 0.7 + rand() * 0.6,
    });
  }
  return items;
}

function smoothstep(edge0: number, edge1: number, value: number): number {
  const t = Math.min(1, Math.max(0, (value - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

/**
 * 血流粒子在给定 x 处的实际位置：近血栓时按隆起轮廓抬升绕行
 * （隆起足迹内完全贴合轮廓上方，不穿模），并钳制在管腔内；
 * s=0.9 时仍位于残余管腔内。
 */
export function flowParticlePosition(particle: FlowParticleSeed, x: number, stenosis: number): Vec3 {
  const r = particle.radialFraction * LUMEN_RADIUS;
  const y0 = r * Math.sin(particle.angle);
  let z = r * Math.cos(particle.angle);
  const top = thrombusTopY(x, z, stenosis);
  // 接近隆起时平滑抬升，进入足迹（|x|≤血栓半长）后完全避让
  const blend = 1 - smoothstep(THROMBUS_LENGTH / 2, THROMBUS_LENGTH / 2 + 0.35, Math.abs(x));
  const targetY = Math.max(y0, top + 0.035);
  const y = y0 + (targetY - y0) * blend;
  // 抬升后仍须在管腔内：必要时向中线收拢 z
  const maxR = LUMEN_RADIUS * 0.94;
  if (y * y + z * z > maxR * maxR) {
    z = Math.sign(z) * Math.sqrt(Math.max(0, maxR * maxR - y * y));
  }
  return { x, y, z };
}

/**
 * 血流粒子速度因子（相对中心最大流速）：抛物线剖面 × 下游流量因子。
 * 血栓上游不受影响，下游平滑过渡到 Q(s)（定性示意）。
 */
export function flowSpeedAt(x: number, radialFraction: number, stenosis: number): number {
  const downstream = smoothstep(THROMBUS_LENGTH / 2, THROMBUS_LENGTH / 2 + 0.45, x);
  const factor = 1 + (flowFactor(stenosis) - 1) * downstream;
  return parabolicSpeed(radialFraction) * factor;
}
