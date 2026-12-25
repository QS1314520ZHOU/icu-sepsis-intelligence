import type {
  AnatomyLayerKey, AnatomyOrganStatus, AnatomyStructure, AnatomySupplement, AnatomySystemKey,
} from './anatomy-types';

/**
 * 六大临床系统 → 真实 Mesh 映射。基础模型 open-anatomy-3d 0.1.0
 * （anatomy-male/female.glb，男女节点一致）；肺实质五叶与肝/肾血管为第二轮
 * 补充模型（ANATOMY_SUPPLEMENTS）。每个 mesh 名均已对 GLB 节点清单逐一核验；
 * 模型中不存在的结构不写在这里，缺失清单见 docs/63-anatomy-3d.md，
 * 不得用合并 mesh 冒充独立结构。
 */
export const ANATOMY_SYSTEMS: Record<AnatomySystemKey, { label: string; structures: AnatomyStructure[]; note?: string }> = {
  respiratory: {
    label: '呼吸',
    structures: [
      // 肺实质五叶：HRA 3D Reference Organ lung v1.4 补充模型（见 ANATOMY_SUPPLEMENTS）
      { mesh: 'lung_upper_l', label: '左肺上叶', color: '#e8a5a0', opacity: 0.9 },
      { mesh: 'lung_lower_l', label: '左肺下叶', color: '#e2a09a', opacity: 0.9 },
      { mesh: 'lung_upper_r', label: '右肺上叶', color: '#e8a5a0', opacity: 0.9 },
      { mesh: 'lung_middle_r', label: '右肺中叶', color: '#ecb0a8', opacity: 0.9 },
      { mesh: 'lung_lower_r', label: '右肺下叶', color: '#e2a09a', opacity: 0.9 },
      // lung_l/lung_r 为 BodyParts3D 支气管树形态（无肺实质），保留与肺叶叠加核对
      { mesh: 'lung_l', label: '左肺支气管树', color: '#d98f86' },
      { mesh: 'lung_r', label: '右肺支气管树', color: '#d98f86' },
      { mesh: 'trachea', label: '气管', color: '#d7a9a0' },
      { mesh: 'bronchi', label: '支气管', color: '#e3b7ad' },
      { mesh: 'larynx', label: '喉', color: '#d8b8a6' },
      { mesh: 'diaphragm', label: '膈肌', color: '#b85a4a' },
    ],
  },
  circulatory: {
    label: '循环',
    structures: [
      { mesh: 'heart', label: '心脏', color: '#b8352c' },
      { mesh: 'aorta', label: '主动脉', color: '#c0392b' },
      { mesh: 'pulmonary_vessels', label: '肺血管', color: '#8e4bb0' },
      { mesh: 'vena_cava_superior', label: '上腔静脉', color: '#2e6db4' },
      { mesh: 'vena_cava_inferior', label: '下腔静脉', color: '#2e6db4' },
      { mesh: 'coronary_arteries', label: '冠状动脉', color: '#d6452f' },
      { mesh: 'carotid_l', label: '左颈动脉', color: '#c0392b' },
      { mesh: 'carotid_r', label: '右颈动脉', color: '#c0392b' },
    ],
  },
  renal: {
    label: '肾脏',
    structures: [
      { mesh: 'kidney_l', label: '左肾', color: '#8a3f35' },
      { mesh: 'kidney_r', label: '右肾', color: '#8a3f35' },
      // 肾动/静脉：BodyParts3D 4.0 独立元素补充模型（见 ANATOMY_SUPPLEMENTS）
      { mesh: 'renal_artery_l', label: '左肾动脉', color: '#c0392b' },
      { mesh: 'renal_artery_r', label: '右肾动脉', color: '#c0392b' },
      { mesh: 'renal_vein_l', label: '左肾静脉', color: '#2e6db4' },
      { mesh: 'renal_vein_r', label: '右肾静脉', color: '#2e6db4' },
      { mesh: 'ureter_l', label: '左输尿管', color: '#b07a70' },
      { mesh: 'ureter_r', label: '右输尿管', color: '#b07a70' },
      { mesh: 'bladder', label: '膀胱', color: '#d9a36a' },
    ],
  },
  coagulation: {
    label: '凝血',
    // 凝血无独立解剖器官，亦无授权明确的现成血栓过程模型：全身视图只展示
    // 血管结构与脾定位；局部机制视图为程序化机制示意（coagulation-mechanism-viewer），
    // 常驻标注非真实患者解剖，默认正常阶段且不随患者状态驱动。
    note: '全身血管定位；局部为凝血机制示意，非真实患者解剖',
    structures: [
      { mesh: 'aorta', label: '主动脉', color: '#c0392b' },
      { mesh: 'arteries_thorax', label: '胸部动脉', color: '#c0392b' },
      { mesh: 'arteries_abdomen', label: '腹部动脉', color: '#c0392b' },
      { mesh: 'veins_thorax', label: '胸部静脉', color: '#2e6db4' },
      { mesh: 'veins_abdomen', label: '腹部静脉', color: '#2e6db4' },
      { mesh: 'spleen', label: '脾', color: '#7a3f4a' },
    ],
  },
  hepatic: {
    label: '肝脏',
    structures: [
      { mesh: 'liver', label: '肝脏', color: '#8a4a2e' },
      // 门静脉/肝动脉/肝静脉：BodyParts3D 4.0 独立元素补充模型
      { mesh: 'portal_vein', label: '门静脉', color: '#5b7fa6' },
      { mesh: 'hepatic_artery', label: '肝动脉', color: '#c0392b' },
      { mesh: 'hepatic_veins', label: '肝静脉（左/中/右）', color: '#2e6db4' },
      { mesh: 'gallbladder', label: '胆囊及胆道', color: '#6b8e5a' },
    ],
  },
  neurologic: {
    label: '神经',
    structures: [
      { mesh: 'brain', label: '大脑', color: '#e4aaa6' },
      { mesh: 'cerebellum', label: '小脑', color: '#d99a9a' },
      { mesh: 'brainstem', label: '脑干', color: '#cf8f8f' },
      { mesh: 'spinal_cord', label: '脊髓', color: '#f2d27a' },
      { mesh: 'cranial_nerves', label: '颅神经', color: '#f2c14e' },
    ],
  },
};

export const ANATOMY_SYSTEM_KEYS = Object.keys(ANATOMY_SYSTEMS) as AnatomySystemKey[];

/** 图层（GLB 场景根下 6 个分组节点名，与 catalog system 字段一致） */
export const ANATOMY_LAYERS: { key: AnatomyLayerKey; label: string; color: string }[] = [
  { key: 'skin', label: '皮肤', color: '#e9b596' },
  { key: 'muscles', label: '肌肉', color: '#b85a4a' },
  { key: 'skeleton', label: '骨骼', color: '#e8e0cc' },
  { key: 'organs', label: '内脏', color: '#c98a7a' },
  { key: 'vessels', label: '血管', color: '#b04a4a' },
  { key: 'nerves', label: '神经', color: '#f2d27a' },
];

/** mesh 名 → 所属系统（拾取反查；aorta 同时属循环与凝血，优先循环） */
export const MESH_TO_SYSTEM: Record<string, { system: AnatomySystemKey; label: string }> = (() => {
  const map: Record<string, { system: AnatomySystemKey; label: string }> = {};
  for (const key of ANATOMY_SYSTEM_KEYS) {
    for (const s of ANATOMY_SYSTEMS[key].structures) {
      if (!map[s.mesh]) map[s.mesh] = { system: key, label: s.label };
    }
  }
  return map;
})();

export function systemOfMesh(mesh: string): AnatomySystemKey | null {
  return MESH_TO_SYSTEM[mesh]?.system ?? null;
}

export function isAnatomySystemKey(key: string): key is AnatomySystemKey {
  return key in ANATOMY_SYSTEMS;
}

/**
 * 临床状态 → 高亮色（明确映射，不以器官自然色代表病情）：
 * unknown 资料不足=中性灰（绝不显示为正常绿），review_required 需复核=橙，
 * no_observed_trigger 未触发= muted 绿。未知状态一律按 unknown 处理。
 */
export const STATUS_HIGHLIGHT: Record<AnatomyOrganStatus, string> = {
  unknown: '#8d9aab',
  review_required: '#e8901c',
  no_observed_trigger: '#1a9c5b',
};

export function normalizeStatus(status: unknown): AnatomyOrganStatus {
  return status === 'review_required' || status === 'no_observed_trigger' ? status : 'unknown';
}

/** 性别 → 本地模型路径（相对路径，适配 iframe 子路径部署；全部本地资源，离线可用） */
export function modelUrlForGender(gender: string): string {
  return gender === '女' ? 'assets/anatomy/anatomy-female.glb' : 'assets/anatomy/anatomy-male.glb';
}

/**
 * 第二轮补充模型与对位参数（实测依据见 docs/63-anatomy-3d.md）：
 * - 肺实质：HRA lung v1.4 男女 GLB 的肺叶子树（几何原样、按叶合并），
 *   HRA 全身参考空间与现有人体同向（米/Y-up/+X 左/+Z 前）但原点不同，
 *   均匀缩放 + 平移对位：肺尖对齐现有支气管树顶、中心对齐胸廓中心。
 * - 肝/肾血管：BodyParts3D 4.0 独立 OBJ 元素（毫米、x 左正/y 后正/z 上正），
 *   与基础模型同源，确定性变换 world=(x/1000+0.0006, z/1000+0.078, -y/1000-0.101)
 *   （以左右肾 OBJ 与基础 GLB 肾包围盒反推，六面偏差 ≤0.6mm），
 *   即 rotationX=-90°、scale=0.001、position=(0.0006, 0.078, -0.101)。
 *   女体无同源血管元素，以肝/双肾包围盒男女仿射映射近似对位（已标注）。
 */
const VESSEL_MALE = { position: [0.0006, 0.078, -0.101] as [number, number, number], rotationX: -Math.PI / 2, scale: 0.001 };
export const ANATOMY_SUPPLEMENTS: AnatomySupplement[] = [
  {
    urlMale: 'assets/anatomy/lung-parenchyma-male.glb',
    urlFemale: 'assets/anatomy/lung-parenchyma-female.glb',
    layer: 'organs',
    transformMale: { position: [0.0007, 0.8495, -0.0039], scale: 0.95 },
    transformFemale: { position: [0.0076, 0.7848, 0.0686], scale: 0.92 },
    extraColors: { lung_hilum_l: '#dfa49d', lung_hilum_r: '#dfa49d' },
  },
  {
    urlMale: 'assets/anatomy/hepatic-renal-vessels.glb',
    urlFemale: 'assets/anatomy/hepatic-renal-vessels.glb',
    layer: 'vessels',
    transformMale: VESSEL_MALE,
    // 女体肝血管：肝包围盒仿射（s=0.847/0.716/0.748）；肾血管：双肾包围盒均匀 0.76
    transformFemale: {
      position: [-0.00202, 0.32696, -0.07406], rotationX: -Math.PI / 2,
      scale: [0.000847, 0.000748, 0.000716],
    },
    meshTransforms: {
      renal_artery_l: { male: VESSEL_MALE, female: { position: [-0.00006, 0.28084, -0.08136], rotationX: -Math.PI / 2, scale: 0.00076 } },
      renal_artery_r: { male: VESSEL_MALE, female: { position: [-0.00006, 0.28084, -0.08136], rotationX: -Math.PI / 2, scale: 0.00076 } },
      renal_vein_l: { male: VESSEL_MALE, female: { position: [-0.00006, 0.28084, -0.08136], rotationX: -Math.PI / 2, scale: 0.00076 } },
      renal_vein_r: { male: VESSEL_MALE, female: { position: [-0.00006, 0.28084, -0.08136], rotationX: -Math.PI / 2, scale: 0.00076 } },
    },
  },
];

export const ANATOMY_ATTRIBUTION =
  'Anatomy: BodyParts3D © The Database Center for Life Science (CC BY 4.0); female organs and lung parenchyma: Human Reference Atlas 3D Reference Organs, HuBMAP (CC BY 4.0); female body: MakeHuman (CC0). Modified by open-anatomy-3d, CC BY 4.0. 仅用于医学可视化，不作为诊断依据。';
