import assert from 'node:assert/strict';
import { test } from 'node:test';
import { readFileSync } from 'node:fs';
import {
  ANATOMY_SUPPLEMENTS, ANATOMY_SYSTEMS, ANATOMY_SYSTEM_KEYS, MESH_TO_SYSTEM, STATUS_HIGHLIGHT,
  modelUrlForGender, normalizeStatus, systemOfMesh,
} from '../src/anatomy/anatomy-structure-registry.ts';

test('六大系统 key 与后端 deterioration organs 一致且结构非空', () => {
  assert.deepEqual([...ANATOMY_SYSTEM_KEYS].sort(),
    ['circulatory', 'coagulation', 'hepatic', 'neurologic', 'renal', 'respiratory']);
  for (const key of ANATOMY_SYSTEM_KEYS) {
    assert.ok(ANATOMY_SYSTEMS[key].structures.length >= 2, key);
    for (const s of ANATOMY_SYSTEMS[key].structures) {
      assert.match(s.mesh, /^[a-z_]+$/, `${key}:${s.mesh}`);
      assert.ok(s.label.length > 0);
    }
  }
});

test('关键器官 mesh 映射到正确系统', () => {
  assert.equal(systemOfMesh('heart'), 'circulatory');
  assert.equal(systemOfMesh('lung_l'), 'respiratory');
  assert.equal(systemOfMesh('lung_r'), 'respiratory');
  assert.equal(systemOfMesh('liver'), 'hepatic');
  assert.equal(systemOfMesh('kidney_l'), 'renal');
  assert.equal(systemOfMesh('kidney_r'), 'renal');
  assert.equal(systemOfMesh('brain'), 'neurologic');
  assert.equal(systemOfMesh('not_a_mesh'), null);
});

test('凝血不冒充血栓：全身只映射血管与脾，局部机制示意明确标注非真实解剖', () => {
  const meshes = ANATOMY_SYSTEMS.coagulation.structures.map((s) => s.mesh);
  assert.ok(!meshes.some((m) => /thrombus|platelet|clot/.test(m)));
  assert.ok(ANATOMY_SYSTEMS.coagulation.note?.includes('机制示意'));
  assert.ok(ANATOMY_SYSTEMS.coagulation.note?.includes('非真实患者解剖'));
});

test('第二轮补充结构映射到正确系统（肺叶/门静脉/肝动脉/肝静脉/肾动静脉）', () => {
  for (const lobe of ['lung_upper_l', 'lung_lower_l', 'lung_upper_r', 'lung_middle_r', 'lung_lower_r']) {
    assert.equal(systemOfMesh(lobe), 'respiratory', lobe);
  }
  for (const vessel of ['portal_vein', 'hepatic_artery', 'hepatic_veins']) {
    assert.equal(systemOfMesh(vessel), 'hepatic', vessel);
  }
  for (const vessel of ['renal_artery_l', 'renal_artery_r', 'renal_vein_l', 'renal_vein_r']) {
    assert.equal(systemOfMesh(vessel), 'renal', vessel);
  }
});

test('补充模型全部本地相对路径且男女对位参数齐全（离线）', () => {
  assert.equal(ANATOMY_SUPPLEMENTS.length, 2);
  for (const sup of ANATOMY_SUPPLEMENTS) {
    for (const url of [sup.urlMale, sup.urlFemale]) {
      assert.match(url, /^assets\/anatomy\/[a-z-]+\.glb$/);
    }
    for (const t of [sup.transformMale, sup.transformFemale]) {
      assert.equal(t.position.length, 3);
      const scales = Array.isArray(t.scale) ? t.scale : [t.scale];
      assert.ok(scales.every((v) => v > 0 && v <= 1));
    }
    for (const override of Object.values(sup.meshTransforms ?? {})) {
      assert.ok(override.male && override.female);
    }
  }
  // 肺实质男女分文件，血管男女共用同源文件
  assert.notEqual(ANATOMY_SUPPLEMENTS[0].urlMale, ANATOMY_SUPPLEMENTS[0].urlFemale);
  assert.equal(ANATOMY_SUPPLEMENTS[1].urlMale, ANATOMY_SUPPLEMENTS[1].urlFemale);
});

test('资料不足保持中性，未知状态不冒充正常', () => {
  assert.equal(normalizeStatus('unknown'), 'unknown');
  assert.equal(normalizeStatus(undefined), 'unknown');
  assert.equal(normalizeStatus('critical'), 'unknown');
  assert.equal(normalizeStatus('review_required'), 'review_required');
  assert.equal(normalizeStatus('no_observed_trigger'), 'no_observed_trigger');
  assert.notEqual(STATUS_HIGHLIGHT.unknown, STATUS_HIGHLIGHT.no_observed_trigger);
});

test('男女模型均为本地相对路径（离线）', () => {
  assert.equal(modelUrlForGender('女'), 'assets/anatomy/anatomy-female.glb');
  assert.equal(modelUrlForGender('男'), 'assets/anatomy/anatomy-male.glb');
  assert.equal(modelUrlForGender(''), 'assets/anatomy/anatomy-male.glb');
  assert.ok(!modelUrlForGender('女').startsWith('http'));
});

test('拾取反查表覆盖全部映射结构', () => {
  for (const key of ANATOMY_SYSTEM_KEYS) {
    for (const s of ANATOMY_SYSTEMS[key].structures) {
      assert.ok(MESH_TO_SYSTEM[s.mesh], s.mesh);
    }
  }
});

test('每系统结构 mesh 均存在于本地 catalog 或补充模型（防仅当前系统空白）', () => {
  const catalog = JSON.parse(readFileSync(new URL('../public/assets/anatomy/catalog.json', import.meta.url), 'utf8')) as { key: string }[];
  const known = new Set(catalog.map((e) => e.key));
  // 补充模型 mesh（肺叶/肝肾血管）不在基础 catalog 中，以 manifest supplements 登记为准
  const manifest = JSON.parse(readFileSync(new URL('../public/assets/anatomy/manifest.json', import.meta.url), 'utf8'));
  const manifestText = JSON.stringify(manifest);
  for (const key of ANATOMY_SYSTEM_KEYS) {
    const present = ANATOMY_SYSTEMS[key].structures.filter(
      (s) => known.has(s.mesh) || manifestText.includes(s.mesh));
    assert.ok(present.length >= 1, `${key} 无可加载结构`);
    assert.equal(present.length, ANATOMY_SYSTEMS[key].structures.length,
      `${key} 存在未登记 mesh: ${ANATOMY_SYSTEMS[key].structures.filter((s) => !present.includes(s)).map((s) => s.mesh)}`);
  }
});
