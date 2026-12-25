import { CommonModule } from '@angular/common';
import {
  AfterViewInit, Component, ElementRef, EventEmitter, OnDestroy, Output, ViewChild,
} from '@angular/core';
import {
  COAG_COLORS, COAG_LEGEND, COAG_STAGES, LUMEN_RADIUS, THROMBUS_LENGTH, THROMBUS_WIDTH,
  VESSEL_LENGTH, WALL_LAYERS, areaStenosis, clampStenosis, downstreamDensity, flowParticlePosition,
  flowSpeedAt, generateFibrinStrands, generateFlowParticles, generatePlatelets,
  generateRedBloodCells, revealedCount, thrombusHeight, wallYAt,
} from './coagulation-mechanism-model';
import type {
  CoagStage, CoagStageKey, FlowParticleSeed, PlateletPlacement,
} from './coagulation-mechanism-model';

/**
 * 凝血机制示意局部视图（程序化几何，无外部模型资产，全部离线）。
 *
 * 医学安全红线：本组件【无 @Input】，绝不接收患者状态，机制图不随
 * 患者凝血指标变化；它只是通用机制教学示意（血管壁三层 / 血小板
 * 聚集 / 纤维蛋白网 / 血栓致狭窄），画布常驻标注「非真实患者解剖」，
 * 不得作为诊断依据。狭窄滑杆与阶段切换仅由使用者手动操作。
 *
 * Three.js 动态 import 分 chunk；WebGL 初始化失败 emit failed，
 * 由父组件决定降级方式。分布与口径换算见 coagulation-mechanism-model。
 */
@Component({
  selector: 'coagulation-mechanism-viewer',
  standalone: true,
  imports: [CommonModule],
  styles: [`
    :host{display:block;min-width:0;font-family:"Microsoft YaHei","PingFang SC",sans-serif;font-size:13px;color:#1f2a37}
    .viewer{display:flex;flex-direction:column;gap:8px;min-width:0}
    .stage{position:relative;height:400px;border:1px solid #d6e2f0;border-radius:6px;background:#f4f8fc;overflow:hidden}
    ::ng-deep .stage canvas{display:block;touch-action:none;cursor:grab}
    ::ng-deep .stage canvas:active{cursor:grabbing}
    .badge{position:absolute;top:8px;left:8px;z-index:2;pointer-events:none;max-width:calc(100% - 16px);box-sizing:border-box;padding:6px 8px;border:1px solid #d6e2f0;border-radius:4px;background:rgba(255,255,255,.9)}
    .badge .title{font-size:13px;font-weight:600;color:#33475f;line-height:1.4}
    .badge .sub{font-size:11.5px;color:#526783;line-height:1.5}
    .loading{position:absolute;inset:0;display:flex;align-items:center;justify-content:center;color:#526783;font-size:13px}
    .toolbar{display:flex;flex-wrap:wrap;gap:8px 14px;align-items:center}
    .group{display:inline-flex;flex-wrap:wrap;gap:4px}
    .group button{border:1px solid #cfddef;background:#fff;color:#33475f;border-radius:4px;padding:4px 10px;font-size:12.5px;font-weight:500;cursor:pointer;font-family:inherit}
    .group button:hover{border-color:#1e6fd9;color:#1e6fd9}
    .group button.on{background:#eaf2fd;border-color:#1e6fd9;color:#1e6fd9}
    .slider{display:inline-flex;flex-wrap:wrap;align-items:center;gap:6px;font-size:12.5px;color:#526783}
    .slider input[type=range]{width:min(220px,45vw);accent-color:#1e6fd9}
    .readout{font-size:12.5px;color:#33475f;font-variant-numeric:tabular-nums;white-space:nowrap}
    .readout b{font-weight:600}
    .desc{margin:0;font-size:12.5px;line-height:1.5;color:#526783}
    .legend{display:flex;flex-wrap:wrap;gap:6px 14px;font-size:12.5px;color:#526783}
    .legend .item{display:inline-flex;align-items:center;gap:5px}
    .legend .swatch{width:12px;height:12px;box-sizing:border-box;border:1px solid rgba(31,42,55,.18);border-radius:2px}
    @media(max-width:800px){.stage{height:340px}.badge .sub{font-size:11px}}
  `],
  template: `
    <div class="viewer">
      <div class="stage" #stage role="img"
        aria-label="凝血机制示意三维图：血管壁三层纵行剖切，血栓偏心附壁隆起，可旋转缩放；非真实患者解剖">
        <div class="badge">
          <div class="title">凝血机制示意 · 非真实患者解剖</div>
          <div class="sub">血管壁三层 / 血小板聚集 / 纤维蛋白网 / 血栓致狭窄；细胞大小为示意比例，不作为诊断依据</div>
        </div>
        <div class="loading" *ngIf="loading && !initError">机制示意加载中…</div>
        <div class="loading" *ngIf="initError">{{ initError }}</div>
      </div>
      <div class="toolbar">
        <span class="group" role="group" aria-label="凝血机制阶段">
          <button type="button" *ngFor="let stage of stages; let i = index"
            [class.on]="activeStageKey === stage.key"
            [attr.aria-pressed]="activeStageKey === stage.key"
            (click)="selectStage(stage)">{{ numerals[i] }}{{ stage.label }}</button>
        </span>
        <span class="group">
          <button type="button" [attr.aria-pressed]="playing" (click)="togglePlay()">{{ playing ? '暂停血流' : '播放血流' }}</button>
        </span>
      </div>
      <div class="toolbar">
        <label class="slider">狭窄程度
          <input type="range" min="0" max="90" step="1" [value]="stenosisPercent"
            (input)="onSlider($any($event.target).value)" aria-label="狭窄直径率（百分比）">
        </label>
        <span class="readout">直径狭窄率 <b>{{ stenosisPercent }}%</b> · 面积狭窄率 <b>{{ areaPercent }}%</b>（等效口径）</span>
      </div>
      <p class="desc">{{ description }}</p>
      <div class="legend" aria-label="图例">
        <span class="item" *ngFor="let item of legend">
          <span class="swatch" [style.background]="item.color"></span>{{ item.label }}
        </span>
      </div>
    </div>`,
})
export class CoagulationMechanismViewer implements AfterViewInit, OnDestroy {
  /** WebGL 初始化失败时通知父组件降级；本组件无 @Input（见类注释红线） */
  @Output() failed = new EventEmitter<string>();

  @ViewChild('stage', { static: true }) stage!: ElementRef<HTMLDivElement>;

  stages = COAG_STAGES;
  legend = COAG_LEGEND;
  numerals = ['①', '②', '③', '④'];
  /** 默认阶段①正常血管 */
  activeStageKey: CoagStageKey | null = 'normal';
  stenosis = 0;
  /** prefers-reduced-motion 时默认暂停 */
  playing = typeof window === 'undefined'
    || !window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  loading = true;
  initError = '';

  private three: any = null;
  private renderer: any = null;
  private scene: any = null;
  private camera: any = null;
  private controls: any = null;
  private dummy: any = null;
  private thrombusMesh: any = null;
  private injuryMesh: any = null;
  private plateletMeshes: { mesh: any; items: PlateletPlacement[] }[] = [];
  private redBloodCellMesh: any = null;
  private redBloodCells = generateRedBloodCells();
  private fibrinMesh: any = null;
  private fibrinStrands = generateFibrinStrands();
  private fibrinIndexPerStrand = 0;
  private flowMesh: any = null;
  private flowSeeds: FlowParticleSeed[] = generateFlowParticles();
  private flowX: number[] = this.flowSeeds.map((s) => s.x);
  private flowRank: number[] = this.flowSeeds.map((s) => s.rank);
  private resizeObserver: ResizeObserver | null = null;
  private rafId: number | null = null;
  private lastFrameTime = 0;
  private userMovedView = false;
  private generation = 0;
  private disposed = false;

  get stenosisPercent(): number {
    return Math.round(this.stenosis * 100);
  }

  get areaPercent(): number {
    return Math.round(areaStenosis(this.stenosis) * 100);
  }

  get description(): string {
    const stage = COAG_STAGES.find((s) => s.key === this.activeStageKey);
    return stage
      ? stage.description
      : '手动调节狭窄程度：血小板、红细胞、纤维蛋白随狭窄率逐批显现，下游流量定性变化（示意）。';
  }

  ngAfterViewInit(): void {
    document.addEventListener('visibilitychange', this.onVisibilityChange);
    void this.init();
  }

  ngOnDestroy(): void {
    this.disposed = true;
    this.generation++;
    document.removeEventListener('visibilitychange', this.onVisibilityChange);
    this.teardownScene();
  }

  selectStage(stage: CoagStage): void {
    this.activeStageKey = stage.key;
    this.stenosis = clampStenosis(stage.stenosis);
    this.applyStenosis();
  }

  onSlider(value: string): void {
    // 拖滑杆取消阶段高亮，与阶段按钮双向同步
    this.activeStageKey = null;
    this.stenosis = clampStenosis(Number(value) / 100);
    this.applyStenosis();
  }

  togglePlay(): void {
    this.playing = !this.playing;
    if (this.playing) this.startLoop();
    else {
      this.stopLoop();
      this.requestRender();
    }
  }

  private onVisibilityChange = (): void => {
    if (document.visibilityState === 'visible') this.startLoop();
    else this.stopLoop();
  };

  private async init(): Promise<void> {
    const gen = ++this.generation;
    try {
      const [THREE, { OrbitControls }, { mergeGeometries }] = await Promise.all([
        import('three'),
        import('three/addons/controls/OrbitControls.js'),
        import('three/addons/utils/BufferGeometryUtils.js'),
      ]);
      if (this.disposed || gen !== this.generation) return;
      this.three = THREE;
      this.setupScene(THREE, OrbitControls);
      this.buildVesselWall();
      this.buildInjuryPatch();
      this.buildThrombus();
      this.buildPlatelets();
      this.buildRedBloodCells();
      this.buildFibrin(mergeGeometries);
      this.buildFlowParticles();
      this.loading = false;
      this.resize();
      this.applyStenosis();
      if (this.playing) this.startLoop();
      else this.requestRender();
    } catch (e) {
      if (!this.disposed && gen === this.generation) {
        this.loading = false;
        this.initError = e instanceof Error ? e.message : '三维示意初始化失败';
        this.teardownScene();
        this.failed.emit(this.initError);
      }
    }
  }

  private setupScene(THREE: any, OrbitControls: any): void {
    const el = this.stage.nativeElement;
    this.renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    if (!this.renderer.getContext()) throw new Error('WebGL 不可用');
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.setClearColor(0x000000, 0);
    el.appendChild(this.renderer.domElement);

    this.scene = new THREE.Scene();
    this.camera = new THREE.PerspectiveCamera(38, 1, 0.01, 50);
    // 光照与现有 anatomy-3d-viewer 同参数
    this.scene.add(new THREE.HemisphereLight(0xffffff, 0xdfe8f2, 1.15));
    const key = new THREE.DirectionalLight(0xffffff, 1.6);
    key.position.set(1.6, 2.4, 2.2);
    this.scene.add(key);
    const fill = new THREE.DirectionalLight(0xeaf2fd, 0.55);
    fill.position.set(-2, 1, -1.6);
    this.scene.add(fill);
    this.dummy = new THREE.Object3D();

    this.controls = new OrbitControls(this.camera, this.renderer.domElement);
    this.controls.enableDamping = false; // 阻尼关：change 触发渲染，与 RAF 合并
    this.controls.enablePan = false;
    this.controls.minDistance = 1.6;
    this.controls.maxDistance = 7;
    this.controls.target.set(0, -0.03, 0);
    this.controls.addEventListener('start', () => { this.userMovedView = true; });
    this.controls.addEventListener('change', () => this.requestRender());

    const ownRenderer = this.renderer;
    (this.renderer.domElement as HTMLCanvasElement).addEventListener('webglcontextlost', (e) => {
      e.preventDefault();
      if (!this.disposed && this.renderer === ownRenderer) this.failed.emit('三维渲染上下文丢失');
    });

    this.resizeObserver = new ResizeObserver(() => {
      this.resize();
      this.requestRender();
    });
    this.resizeObserver.observe(el);
  }

  /**
   * 血管壁三层同心管：每层开放管 thetaLength=270°，留 90° 纵行剖切窗
   * 朝向相机上方（窗中心约 +41°，即上方偏前）露出管腔；两端 Ring
   * 封截面、剖切边以径向条封口，三层截面色区分。
   * Cylinder 局部 x=r·sinθ、z=r·cosθ，rotateZ(π/2) 后 y=r·sinθ，
   * 故 θ 即 atan2(y,z) 方位角；Ring 需换算 thetaStart=π−(start+length)。
   */
  private buildVesselWall(): void {
    const THREE = this.three;
    const openingCenter = 0.707; // ≈40.5°
    const thetaStart = openingCenter + Math.PI / 4;
    const thetaLength = Math.PI * 1.5;
    const ringThetaStart = Math.PI - (thetaStart + thetaLength);
    const sectionColors: Record<string, string> = {
      intima: '#c98d84', media: '#a5665c', adventitia: '#b8a38d',
    };
    const group = new THREE.Group();

    for (const layer of WALL_LAYERS) {
      const material = new THREE.MeshStandardMaterial({
        color: layer.color, roughness: 0.75, metalness: 0.02, side: THREE.DoubleSide,
      });
      const sectionMaterial = new THREE.MeshStandardMaterial({
        color: sectionColors[layer.key], roughness: 0.85, metalness: 0.02, side: THREE.DoubleSide,
      });
      // 每层外表面；相邻层内表面与之重合故不重复建（避免共面闪烁），
      // 仅内膜另建管腔内表面（略浅）。
      const outer = new THREE.CylinderGeometry(
        layer.outerRadius, layer.outerRadius, VESSEL_LENGTH, 72, 1, true, thetaStart, thetaLength,
      );
      outer.rotateZ(Math.PI / 2);
      group.add(new THREE.Mesh(outer, material));
      if (layer.key === 'intima') {
        const inner = new THREE.CylinderGeometry(
          layer.innerRadius, layer.innerRadius, VESSEL_LENGTH, 72, 1, true, thetaStart, thetaLength,
        );
        inner.rotateZ(Math.PI / 2);
        group.add(new THREE.Mesh(inner, new THREE.MeshStandardMaterial({
          color: '#e2b3aa', roughness: 0.65, metalness: 0.02, side: THREE.DoubleSide,
        })));
      }
      // 两端截面环
      for (const endX of [-VESSEL_LENGTH / 2, VESSEL_LENGTH / 2]) {
        const ring = new THREE.RingGeometry(
          layer.innerRadius, layer.outerRadius, 72, 1, ringThetaStart, thetaLength,
        );
        ring.rotateY(Math.PI / 2);
        const ringMesh = new THREE.Mesh(ring, sectionMaterial);
        ringMesh.position.x = endX;
        group.add(ringMesh);
      }
      // 剖切边径向封口条（两条）
      const thickness = layer.outerRadius - layer.innerRadius;
      const midRadius = (layer.innerRadius + layer.outerRadius) / 2;
      for (const theta of [thetaStart, thetaStart + thetaLength]) {
        const strip = new THREE.PlaneGeometry(VESSEL_LENGTH, thickness);
        strip.rotateX(Math.PI / 2 - theta);
        const stripMesh = new THREE.Mesh(strip, sectionMaterial);
        stripMesh.position.set(0, Math.sin(theta) * midRadius, Math.cos(theta) * midRadius);
        group.add(stripMesh);
      }
    }
    this.scene.add(group);
  }

  /** 内皮损伤斑片：不规则扁平斑贴合管腔底部内壁（-Y 侧） */
  private buildInjuryPatch(): void {
    const THREE = this.three;
    const halfLength = 0.78;
    const halfWidth = 0.42;
    const geometry = new THREE.PlaneGeometry(halfLength * 2, halfWidth * 2, 28, 16);
    geometry.rotateX(-Math.PI / 2);
    const pos = geometry.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      let x = pos.getX(i);
      let z = pos.getZ(i);
      // 边界按方位角噪声收缩成不规则斑形
      const angle = Math.atan2(z / halfWidth, x / halfLength);
      const boundary = 1 + 0.16 * Math.sin(3 * angle + 1) + 0.09 * Math.sin(5 * angle + 0.5);
      const q = Math.hypot(x / halfLength, z / halfWidth);
      if (q > boundary) {
        x *= boundary / q;
        z *= boundary / q;
      }
      pos.setXYZ(i, x, wallYAt(z) + 0.012, z);
    }
    geometry.computeVertexNormals();
    const material = new THREE.MeshStandardMaterial({
      color: COAG_COLORS.injury, roughness: 0.9, metalness: 0.02,
      transparent: true, opacity: 0, depthWrite: false,
      polygonOffset: true, polygonOffsetFactor: -1, side: THREE.DoubleSide,
    });
    this.injuryMesh = new THREE.Mesh(geometry, material);
    this.injuryMesh.renderOrder = 1;
    this.injuryMesh.visible = false;
    this.scene.add(this.injuryMesh);
  }

  /**
   * 血栓：Lathe 半椭球剖面沿 X 拉长的偏心附壁隆起，底贴损伤区，
   * 顶点固定频率噪声（接缝连续）；半透明透视内部构成。
   * 高度由 applyStenosis 按 h=s×2R 缩放 Y。
   */
  private buildThrombus(): void {
    const THREE = this.three;
    const profile: any[] = [];
    const steps = 24;
    for (let i = 0; i <= steps; i++) {
      const phi = (i / steps) * (Math.PI / 2);
      profile.push(new THREE.Vector2(Math.cos(phi), Math.sin(phi)));
    }
    const geometry = new THREE.LatheGeometry(profile, 56);
    const pos = geometry.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      const x = pos.getX(i);
      const y = pos.getY(i);
      const z = pos.getZ(i);
      const theta = Math.atan2(z, x);
      const bulge = Math.sin(Math.PI * Math.min(1, y));
      const radial = 1 + bulge * (0.05 * Math.sin(3 * theta) + 0.035 * Math.sin(5 * theta + 1.3)
        + 0.025 * Math.sin(8 * theta + 2.1));
      pos.setXYZ(i, x * radial, y * (1 + 0.03 * Math.sin(4 * theta + 0.7) * bulge), z * radial);
    }
    geometry.computeVertexNormals();
    const material = new THREE.MeshStandardMaterial({
      color: COAG_COLORS.thrombus, roughness: 0.55, metalness: 0.02,
      transparent: true, opacity: 0.35, depthWrite: false, side: THREE.DoubleSide,
    });
    this.thrombusMesh = new THREE.Mesh(geometry, material);
    this.thrombusMesh.position.y = -LUMEN_RADIUS;
    this.thrombusMesh.renderOrder = 3;
    this.thrombusMesh.visible = false;
    this.scene.add(this.thrombusMesh);
  }

  /** 血小板：静息扁椭球与活化伪足两套 InstancedMesh，按 appearAt 截断显现 */
  private buildPlatelets(): void {
    const THREE = this.three;
    const resting = new THREE.SphereGeometry(0.045, 14, 10);
    resting.scale(1, 0.35, 0.8);
    const activated = new THREE.SphereGeometry(0.042, 20, 14);
    const pos = activated.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      const v = new THREE.Vector3(pos.getX(i), pos.getY(i), pos.getZ(i));
      const theta = Math.atan2(v.z, v.x);
      const phi = Math.acos(Math.min(1, Math.max(-1, v.y / 0.042)));
      const spike = Math.pow(Math.max(0, Math.sin(5 * theta + 2.2 * Math.sin(3 * phi))), 3) * 0.38
        + 0.12 * Math.sin(7 * theta + 4 * phi);
      v.multiplyScalar(1 + spike);
      pos.setXYZ(i, v.x, v.y, v.z);
    }
    activated.scale(1, 0.55, 1);
    activated.computeVertexNormals();

    const material = new THREE.MeshStandardMaterial({
      color: COAG_COLORS.platelet, roughness: 0.5, metalness: 0.02,
      emissive: COAG_COLORS.platelet, emissiveIntensity: 0.12,
    });
    const all = generatePlatelets();
    const groups = [
      { geometry: resting, items: all.filter((p) => !p.activated) },
      { geometry: activated, items: all.filter((p) => p.activated) },
    ];
    for (const { geometry, items } of groups) {
      const mesh = new THREE.InstancedMesh(geometry, material, items.length);
      items.forEach((item, i) => {
        this.dummy.position.set(item.position.x, item.position.y, item.position.z);
        this.dummy.rotation.set(item.rotation.x, item.rotation.y, item.rotation.z);
        this.dummy.scale.setScalar(item.scale);
        this.dummy.updateMatrix();
        mesh.setMatrixAt(i, this.dummy.matrix);
      });
      mesh.instanceMatrix.needsUpdate = true;
      mesh.frustumCulled = false;
      mesh.count = 0;
      this.scene.add(mesh);
      this.plateletMeshes.push({ mesh, items });
    }
  }

  /** 红细胞：Lathe 双凹圆盘（半径 0.075，中心厚 0.018、边缘厚约 0.045） */
  private buildRedBloodCells(): void {
    const THREE = this.three;
    const radius = 0.075;
    const steps = 12;
    const halfThickness = (u: number): number =>
      0.0225 * (0.4 + 0.6 * u * u) * Math.cos(Math.pow(u, 3) * 1.335);
    const profile: any[] = [];
    for (let i = 0; i <= steps; i++) {
      const u = i / steps;
      profile.push(new THREE.Vector2(radius * u, halfThickness(u)));
    }
    profile.push(new THREE.Vector2(radius, 0));
    for (let i = steps; i >= 0; i--) {
      const u = i / steps;
      profile.push(new THREE.Vector2(radius * u, -halfThickness(u)));
    }
    const geometry = new THREE.LatheGeometry(profile, 28);
    const material = new THREE.MeshStandardMaterial({
      color: COAG_COLORS.redBloodCell, roughness: 0.5, metalness: 0.02,
      emissive: COAG_COLORS.redBloodCell, emissiveIntensity: 0.15, side: THREE.DoubleSide,
    });
    const mesh = new THREE.InstancedMesh(geometry, material, this.redBloodCells.length);
    this.redBloodCells.forEach((item, i) => {
      this.dummy.position.set(item.position.x, item.position.y, item.position.z);
      this.dummy.rotation.set(item.rotation.x, item.rotation.y, item.rotation.z);
      this.dummy.scale.setScalar(item.scale);
      this.dummy.updateMatrix();
      mesh.setMatrixAt(i, this.dummy.matrix);
    });
    mesh.instanceMatrix.needsUpdate = true;
    mesh.frustumCulled = false;
    mesh.count = 0;
    this.redBloodCellMesh = mesh;
    this.scene.add(mesh);
  }

  /**
   * 纤维蛋白网：每条细丝 TubeGeometry（半径 0.006），按 appearAt
   * 顺序合并为单 geometry，以 drawRange 分批显现（每条索引数相同）。
   */
  private buildFibrin(mergeGeometries: (geometries: any[]) => any): void {
    const THREE = this.three;
    const tubes = this.fibrinStrands.map((strand) => {
      const curve = new THREE.CatmullRomCurve3(
        strand.points.map((p) => new THREE.Vector3(p.x, p.y, p.z)),
      );
      return new THREE.TubeGeometry(curve, 24, 0.006, 5, false);
    });
    this.fibrinIndexPerStrand = tubes[0]?.index?.count ?? 0;
    const merged = mergeGeometries(tubes);
    tubes.forEach((t) => t.dispose());
    const material = new THREE.MeshStandardMaterial({
      color: COAG_COLORS.fibrin, roughness: 0.85, metalness: 0.02,
      emissive: COAG_COLORS.fibrin, emissiveIntensity: 0.22,
    });
    this.fibrinMesh = new THREE.Mesh(merged, material);
    this.fibrinMesh.frustumCulled = false;
    merged.setDrawRange(0, 0);
    this.scene.add(this.fibrinMesh);
  }

  /** 血流粒子：宝蓝小球 InstancedMesh，沿 X 流动、近血栓绕行 */
  private buildFlowParticles(): void {
    const THREE = this.three;
    const geometry = new THREE.SphereGeometry(0.016, 10, 8);
    const material = new THREE.MeshBasicMaterial({
      color: COAG_COLORS.flow, transparent: true, opacity: 0.85, depthWrite: false,
    });
    this.flowMesh = new THREE.InstancedMesh(geometry, material, this.flowSeeds.length);
    this.flowMesh.frustumCulled = false;
    this.flowMesh.renderOrder = 4;
    this.scene.add(this.flowMesh);
  }

  /** 按当前狭窄率刷新血栓高度、损伤斑与各内容物显现数量 */
  private applyStenosis(): void {
    const s = this.stenosis;
    if (this.thrombusMesh) {
      this.thrombusMesh.visible = s > 0.003;
      this.thrombusMesh.scale.set(
        THROMBUS_LENGTH / 2, Math.max(thrombusHeight(s), 0.001), THROMBUS_WIDTH / 2,
      );
    }
    if (this.injuryMesh) {
      this.injuryMesh.visible = s > 0.003;
      this.injuryMesh.material.opacity = Math.min(1, s / 0.08) * 0.95;
    }
    for (const { mesh, items } of this.plateletMeshes) {
      mesh.count = revealedCount(items, s);
    }
    if (this.redBloodCellMesh) {
      this.redBloodCellMesh.count = revealedCount(this.redBloodCells, s);
    }
    if (this.fibrinMesh) {
      const visible = revealedCount(this.fibrinStrands, s);
      this.fibrinMesh.geometry.setDrawRange(0, visible * this.fibrinIndexPerStrand);
    }
    this.updateFlowParticles(0);
    this.requestRender();
  }

  /**
   * 推进并摆放血流粒子：抛物线速度剖面，下游乘流量因子 Q(s)；
   * s≥0.85 下游按密度稀疏化。dt=0 时仅按当前 s 重新绕行摆放。
   */
  private updateFlowParticles(dt: number): void {
    if (!this.flowMesh) return;
    const s = this.stenosis;
    const density = downstreamDensity(s);
    for (let i = 0; i < this.flowSeeds.length; i++) {
      const seed = this.flowSeeds[i];
      if (dt > 0) {
        this.flowX[i] += dt * 0.6 * flowSpeedAt(this.flowX[i], seed.radialFraction, s);
        if (this.flowX[i] > VESSEL_LENGTH / 2) {
          this.flowX[i] -= VESSEL_LENGTH;
          this.flowRank[i] = (this.flowRank[i] + 0.37) % 1;
        }
      }
      const pos = flowParticlePosition(seed, this.flowX[i], s);
      const hiddenDownstream = this.flowX[i] > THROMBUS_LENGTH / 2 && this.flowRank[i] > density;
      this.dummy.position.set(pos.x, pos.y, pos.z);
      this.dummy.rotation.set(0, 0, 0);
      this.dummy.scale.setScalar(hiddenDownstream ? 0.0001 : seed.scale);
      this.dummy.updateMatrix();
      this.flowMesh.setMatrixAt(i, this.dummy.matrix);
    }
    this.flowMesh.instanceMatrix.needsUpdate = true;
  }

  private canAnimate(): boolean {
    return this.playing && !this.disposed && !!this.renderer
      && document.visibilityState === 'visible';
  }

  /** RAF 仅在播放中、组件存活且页面可见时运行 */
  private startLoop(): void {
    if (this.rafId !== null || !this.canAnimate()) return;
    this.lastFrameTime = performance.now();
    const tick = (now: number): void => {
      this.rafId = null;
      if (!this.canAnimate()) return;
      const dt = Math.min(0.05, Math.max(0, (now - this.lastFrameTime) / 1000));
      this.lastFrameTime = now;
      this.updateFlowParticles(dt);
      this.render();
      if (this.canAnimate()) this.rafId = requestAnimationFrame(tick);
    };
    this.rafId = requestAnimationFrame(tick);
  }

  private stopLoop(): void {
    if (this.rafId !== null) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
  }

  /**
   * 按需渲染请求：播放中由 RAF 循环统一绘制（与 OrbitControls change
   * 合并，不重复渲染）；暂停时合并为单帧 RAF。
   */
  private requestRender(): void {
    if (!this.renderer || this.disposed) return;
    if (this.canAnimate()) {
      this.startLoop();
      return;
    }
    if (this.rafId !== null) return;
    this.rafId = requestAnimationFrame(() => {
      this.rafId = null;
      this.render();
      if (this.canAnimate()) this.startLoop();
    });
  }

  private resize(): void {
    if (!this.renderer || !this.camera) return;
    const el = this.stage.nativeElement;
    const width = Math.max(el.clientWidth, 200);
    const height = Math.max(el.clientHeight, 260);
    this.renderer.setSize(width, height);
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    if (!this.userMovedView) this.fitCamera();
  }

  /** 按画布宽高比取景，保证血管全长可见（用户旋转后不再干预） */
  private fitCamera(): void {
    const aspect = this.camera.aspect || 1;
    const halfFovTan = Math.tan((38 / 2) * (Math.PI / 180));
    const dist = Math.min(7, Math.max(2.95, 1.82 / (aspect * halfFovTan)));
    const dir = new this.three.Vector3(0.45, 1.85, 3.35).normalize();
    this.camera.position.copy(dir.multiplyScalar(dist)).add(this.controls.target);
    this.controls.update();
  }

  private render(): void {
    if (this.renderer && this.scene && this.camera) {
      this.renderer.render(this.scene, this.camera);
    }
  }

  /** 停 RAF 并释放全部 geometry/material/renderer（forceContextLoss） */
  private teardownScene(): void {
    this.stopLoop();
    this.resizeObserver?.disconnect();
    this.resizeObserver = null;
    this.controls?.dispose();
    if (this.scene) {
      this.scene.traverse((obj: any) => {
        obj.geometry?.dispose?.();
        const mats = Array.isArray(obj.material) ? obj.material : obj.material ? [obj.material] : [];
        mats.forEach((m: any) => m.dispose?.());
        if (obj.isInstancedMesh) obj.dispose?.();
      });
    }
    this.renderer?.dispose();
    this.renderer?.forceContextLoss?.();
    this.renderer?.domElement?.remove();
    this.scene = null;
    this.renderer = null;
    this.camera = null;
    this.controls = null;
    this.thrombusMesh = null;
    this.injuryMesh = null;
    this.plateletMeshes = [];
    this.redBloodCellMesh = null;
    this.fibrinMesh = null;
    this.flowMesh = null;
  }
}
