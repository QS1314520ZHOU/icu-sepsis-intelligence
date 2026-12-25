import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  ANATOMY_SYSTEMS, ANATOMY_SYSTEM_KEYS, MESH_TO_SYSTEM, STATUS_HIGHLIGHT,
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

test('凝血不冒充血栓：只映射血管与脾并带说明', () => {
  const meshes = ANATOMY_SYSTEMS.coagulation.structures.map((s) => s.mesh);
  assert.ok(!meshes.some((m) => /thrombus|platelet|clot/.test(m)));
  assert.ok(ANATOMY_SYSTEMS.coagulation.note?.includes('无独立血栓模型'));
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
