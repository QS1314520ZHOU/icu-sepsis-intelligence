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
}

export type AnatomyLayerKey = 'skin' | 'skeleton' | 'muscles' | 'organs' | 'vessels' | 'nerves';

export interface AnatomyPick {
  system: AnatomySystemKey;
  mesh: string;
  label: string;
}
