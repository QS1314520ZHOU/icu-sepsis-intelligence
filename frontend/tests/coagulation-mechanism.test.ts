import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  COAG_STAGES, MAX_STENOSIS, areaStenosis, clampStenosis, diameterStenosisFromArea,
  flowFactor, generatePlatelets, mulberry32, revealedCount, thrombusHeight,
} from '../src/anatomy/coagulation-mechanism-model.ts';

test('凝血机制示意四阶段默认正常血管，狭窄递增且不超上限', () => {
  assert.equal(COAG_STAGES.length, 4);
  assert.equal(COAG_STAGES[0].stenosis, 0);
  for (let i = 1; i < COAG_STAGES.length; i++) {
    assert.ok(COAG_STAGES[i].stenosis > COAG_STAGES[i - 1].stenosis);
  }
  assert.ok(COAG_STAGES.every((s) => s.stenosis <= MAX_STENOSIS));
});

test('狭窄直径/面积双口径换算闭合', () => {
  assert.equal(areaStenosis(0), 0);
  assert.ok(Math.abs(areaStenosis(0.5) - 0.75) < 1e-9);
  for (const s of [0.08, 0.45, 0.75, 0.9]) {
    assert.ok(Math.abs(diameterStenosisFromArea(areaStenosis(s)) - s) < 1e-9, String(s));
  }
  assert.equal(clampStenosis(-1), 0);
  assert.equal(clampStenosis(2), MAX_STENOSIS);
});

test('血栓高度与流量因子口径（定性示意）', () => {
  assert.equal(thrombusHeight(0), 0);
  assert.ok(thrombusHeight(0.75) > thrombusHeight(0.45));
  assert.equal(flowFactor(0), 1);
  assert.ok(flowFactor(0.9) < flowFactor(0.45));
  assert.ok(flowFactor(0.9) > 0);
});

test('分布生成确定性（固定种子可复现截图）且显现随狭窄递增', () => {
  const a = generatePlatelets();
  const b = generatePlatelets();
  assert.deepEqual(a, b);
  assert.equal(revealedCount(a, 0), 0);
  assert.ok(revealedCount(a, 0.45) > revealedCount(a, 0.08));
  assert.equal(revealedCount(a, MAX_STENOSIS), a.length);
  const rng = mulberry32(42);
  assert.equal(rng(), mulberry32(42)());
});
