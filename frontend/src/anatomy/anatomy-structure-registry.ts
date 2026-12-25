import type { AnatomyLayerKey, AnatomyOrganStatus, AnatomyStructure, AnatomySystemKey } from './anatomy-types';

/**
 * 六大临床系统 → open-anatomy-3d 0.1.0 真实 Mesh 映射。
 * 每个 mesh 名均已对 anatomy-male.glb / anatomy-female.glb 的 glTF 节点清单逐一核验
 * （男女一致）。模型中不存在的结构不写在这里，缺失清单见 docs/63-anatomy-3d.md，
 * 不得用合并 mesh 冒充独立结构（如门静脉、肾动静脉埋在区域血管合并 mesh 中，不单独映射）。
 */
export const ANATOMY_SYSTEMS: Record<AnatomySystemKey, { label: string; structures: AnatomyStructure[]; note?: string }> = {
  respiratory: {
    label: '呼吸',
    structures: [
      { mesh: 'lung_l', label: '左肺', color: '#e8a5a0' },
      { mesh: 'lung_r', label: '右肺', color: '#e8a5a0' },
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
      { mesh: 'ureter_l', label: '左输尿管', color: '#b07a70' },
      { mesh: 'ureter_r', label: '右输尿管', color: '#b07a70' },
      { mesh: 'bladder', label: '膀胱', color: '#d9a36a' },
    ],
  },
  coagulation: {
    label: '凝血',
    // 凝血无独立解剖器官，模型中亦无血栓/血小板 mesh：只展示血管结构与脾，
    // 不冒充血栓或凝血过程；临床判断仍以血小板等证据为准。
    note: '血管结构示意；无独立血栓模型',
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

export const ANATOMY_ATTRIBUTION =
  'Anatomy: BodyParts3D © The Database Center for Life Science (CC BY 4.0); female organs: Human Reference Atlas 3D Reference Organs, HuBMAP (CC BY 4.0); female body: MakeHuman (CC0). Modified by open-anatomy-3d, CC BY 4.0. 仅用于医学可视化，不作为诊断依据。';
