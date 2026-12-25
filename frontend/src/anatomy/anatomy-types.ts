/** 六大临床系统 key，与后端 deterioration organs[].key 一致，不得另造一套。 */
export type AnatomySystemKey =
  | 'respiratory' | 'circulatory' | 'renal' | 'coagulation' | 'hepatic' | 'neurologic';

/** 后端状态三值：unknown=资料不足（不是正常），review_required=需复核，no_observed_trigger=未触发。 */
export type AnatomyOrganStatus = 'unknown' | 'review_required' | 'no_observed_trigger';

export interface AnatomyOrganState {
  key: string;
  label: string;
  status: string;
}

export interface AnatomyStructure {
  /** GLB 内真实 mesh/node 名（已逐一核验，见 docs 映射表） */
  mesh: string;
  /** 中文名（catalog 只有英文，此处维护） */
  label: string;
  /** catalog 建议色，渲染时赋材质（GLB 本身无材质） */
  color: string;
  /** 基础不透明度（默认 1；肺叶略透以便看见内部支气管树） */
  opacity?: number;
}

/** 补充模型对位变换：加载层应用，原始几何不修改。rotationX 为绕 X 轴弧度。 */
export interface AnatomyTransform {
  position: [number, number, number];
  rotationX?: number;
  scale: number | [number, number, number];
}

/**
 * 第二轮补充模型（肺实质/肝肾血管）：独立本地 GLB，几何为上游原样
 * （肺叶按子树合并、血管保留 BodyParts3D 毫米坐标），对位参数在此维护，
 * 来源/授权/SHA256 见 assets/anatomy/manifest.json 与 docs/63-anatomy-3d.md。
 */
export interface AnatomySupplement {
  /** 男女共用文件时两者相同；全部本地相对路径（离线） */
  urlMale: string;
  urlFemale: string;
  layer: AnatomyLayerKey;
  /** 整组变换（肺实质男女各一份对位参数） */
  transformMale: AnatomyTransform;
  transformFemale: AnatomyTransform;
  /** 个别 mesh 覆盖变换（肝/肾血管女体锚点不同） */
  meshTransforms?: Record<string, { male: AnatomyTransform; female: AnatomyTransform }>;
  /** 未进系统映射的附属 mesh 基础色（如肺门） */
  extraColors?: Record<string, string>;
}

export type AnatomyLayerKey = 'skin' | 'skeleton' | 'muscles' | 'organs' | 'vessels' | 'nerves';

export interface AnatomyPick {
  system: AnatomySystemKey;
  mesh: string;
  label: string;
}
