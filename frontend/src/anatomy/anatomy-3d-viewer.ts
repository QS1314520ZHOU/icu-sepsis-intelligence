import { CommonModule } from '@angular/common';
import {
  AfterViewInit, Component, ElementRef, EventEmitter, Input, OnChanges, OnDestroy, Output, ViewChild,
} from '@angular/core';
import {
  ANATOMY_ATTRIBUTION, ANATOMY_LAYERS, ANATOMY_SUPPLEMENTS, ANATOMY_SYSTEMS, MESH_TO_SYSTEM,
  STATUS_HIGHLIGHT, isAnatomySystemKey, modelUrlForGender, normalizeStatus,
} from './anatomy-structure-registry';
import type {
  AnatomyLayerKey, AnatomyOrganState, AnatomyPick, AnatomySupplement, AnatomySystemKey,
} from './anatomy-types';
import { CoagulationMechanismViewer } from './coagulation-mechanism-viewer';

/** 结构基础不透明度（registry 配置，如肺叶略透以便看见内部支气管树） */
const STRUCTURE_OPACITY = new Map<string, number>(
  (Object.keys(ANATOMY_SYSTEMS) as AnatomySystemKey[])
    .flatMap((key) => ANATOMY_SYSTEMS[key].structures)
    .filter((s) => s.opacity !== undefined)
    .map((s) => [s.mesh, s.opacity as number]),
);

/** GLB 字节缓存：同性别模型跨患者/重挂载不重复下载（解析仍逐实例，材质互不干扰） */
const bufferCache = new Map<string, Promise<ArrayBuffer>>();

function fetchModel(url: string, onProgress: (pct: number) => void): Promise<ArrayBuffer> {
  let cached = bufferCache.get(url);
  if (!cached) {
    cached = new Promise<ArrayBuffer>((resolve, reject) => {
      const xhr = new XMLHttpRequest();
      xhr.open('GET', url);
      xhr.responseType = 'arraybuffer';
      xhr.onprogress = (e) => { if (e.lengthComputable) onProgress(Math.round((e.loaded / e.total) * 100)); };
      xhr.onload = () => (xhr.status >= 200 && xhr.status < 300 ? resolve(xhr.response as ArrayBuffer) : reject(new Error(`模型加载失败（${xhr.status}）`)));
      xhr.onerror = () => reject(new Error('模型加载失败（网络错误）'));
      xhr.send();
    });
    bufferCache.set(url, cached);
    cached.catch(() => bufferCache.delete(url));
  }
  return cached;
}

/**
 * 六大系统 3D 解剖查看器。只负责可视化与交互，不做任何临床判断：
 * 状态颜色来自后端 organs[].status 的明确映射，资料不足保持中性灰。
 * Three.js 动态 import 分 chunk，GLB 从本地静态目录加载（离线可用），
 * 加载失败 emit failed，由父组件降级回原 SVG。
 */
@Component({
  selector: 'anatomy-3d-viewer',
  standalone: true,
  imports: [CommonModule, CoagulationMechanismViewer],
  styleUrl: './anatomy-3d-viewer.css',
  template: `
    <div class="viewer" [attr.aria-busy]="loading">
      <div class="toolbar" *ngIf="selected === 'coagulation' && !loading">
        <span class="group" role="group" aria-label="凝血视图">
          <button type="button" [class.on]="!mechanismMode" (click)="mechanismMode = false">全身血管定位</button>
          <button type="button" [class.on]="mechanismMode" (click)="mechanismMode = true">局部机制示意</button>
        </span>
      </div>
      <coagulation-mechanism-viewer *ngIf="selected === 'coagulation' && mechanismMode && !loading"
        (failed)="mechanismMode = false"></coagulation-mechanism-viewer>
      <div class="stage" #stage [style.display]="mechanismActive ? 'none' : ''" role="img" aria-label="六大系统三维解剖模型，可旋转缩放，点击器官查看对应系统证据">
        <div class="loading" *ngIf="loading">
          <div class="bar"><i [style.width.%]="progress"></i></div>
          <span>模型加载中 {{ progress }}%</span>
        </div>
      </div>
      <div class="toolbar" *ngIf="!loading && !mechanismActive">
        <span class="group" role="group" aria-label="视角">
          <button type="button" (click)="setView('front')">正面</button>
          <button type="button" (click)="setView('back')">背面</button>
          <button type="button" (click)="setView('left')">左侧</button>
          <button type="button" (click)="setView('right')">右侧</button>
          <button type="button" (click)="resetView()">恢复默认</button>
        </span>
        <span class="group" role="group" aria-label="显示范围">
          <button type="button" [class.on]="!onlySystem" (click)="setOnlySystem(false)">显示全部</button>
          <button type="button" [class.on]="onlySystem" (click)="setOnlySystem(true)">仅当前系统</button>
          <button type="button" *ngIf="pickedMesh && !hiddenMeshes.has(pickedMesh)" (click)="hidePicked()">隐藏该器官</button>
          <button type="button" *ngIf="hiddenMeshes.size" (click)="restoreHidden()">恢复器官</button>
        </span>
        <span class="group layers" role="group" aria-label="图层">
          <button type="button" *ngFor="let layer of layers" [class.on]="layerOn[layer.key]"
            [attr.aria-pressed]="layerOn[layer.key]" (click)="toggleLayer(layer.key)">{{ layer.label }}</button>
        </span>
        <label class="slider">皮肤透明度
          <input type="range" min="0" max="100" [value]="skinOpacity" (input)="setSkinOpacity($any($event.target).value)" aria-label="皮肤透明度">
        </label>
        <label class="slider check">
          <input type="checkbox" [checked]="clipping" (change)="setClipping($any($event.target).checked)"> 剖切
          <input type="range" min="-40" max="40" [value]="clipPos" [disabled]="!clipping"
            (input)="setClipPos($any($event.target).value)" aria-label="剖切位置">
        </label>
      </div>
      <p class="picked" *ngIf="pickedLabel && !mechanismActive">已选：{{ pickedLabel }}<span *ngIf="systemNote"> · {{ systemNote }}</span></p>
      <p class="picked" *ngIf="supplementFailed && !mechanismActive">补充结构（肺叶/肝肾血管）加载失败，已显示基础模型</p>
      <div class="source-row"><button type="button" class="source-btn" [attr.aria-expanded]="showAttribution" (click)="showAttribution = !showAttribution">模型来源</button></div>
      <p class="attribution-pop" *ngIf="showAttribution" role="note">{{ attribution }}</p>
    </div>`,
})
export class Anatomy3DViewer implements AfterViewInit, OnChanges, OnDestroy {
  @Input() organs: AnatomyOrganState[] = [];
  @Input() selected = '';
  @Input() gender = '';
  @Output() select = new EventEmitter<AnatomyPick | null>();
  @Output() failed = new EventEmitter<string>();

  @ViewChild('stage', { static: true }) stage!: ElementRef<HTMLDivElement>;

  loading = true;
  progress = 0;
  onlySystem = false;
  skinOpacity = 18;
  clipping = false;
  clipPos = 0;
  pickedMesh = '';
  pickedLabel = '';
  hiddenMeshes = new Set<string>();
  layers = ANATOMY_LAYERS;
  layerOn: Record<AnatomyLayerKey, boolean> = { skin: true, muscles: false, skeleton: false, organs: true, vessels: true, nerves: true };
  attribution = ANATOMY_ATTRIBUTION;
  showAttribution = false;
  /** 凝血局部机制示意开关（默认全身血管定位；机制图不接收患者状态） */
  mechanismMode = false;
  supplementFailed = false;

  get mechanismActive(): boolean {
    return this.selected === 'coagulation' && this.mechanismMode && !this.loading;
  }

  private three: any = null;
  private renderer: any = null;
  private scene: any = null;
  private camera: any = null;
  private controls: any = null;
  private raycaster: any = null;
  private clipPlane: any = null;
  private meshes = new Map<string, any>();
  private meshLayer = new Map<string, string>();
  private baseColors = new Map<string, string>();
  private resizeObserver: ResizeObserver | null = null;
  private generation = 0;
  private disposed = false;
  private downAt: { x: number; y: number } | null = null;
  private loadedGender: string | null = null;
  private viewReady = false;
  private prevSelected = '';
  private tearingDown = false;

  get systemNote(): string {
    return isAnatomySystemKey(this.selected) ? (ANATOMY_SYSTEMS[this.selected].note ?? '') : '';
  }

  ngAfterViewInit(): void { this.viewReady = true; void this.init(); }

  ngOnChanges(): void {
    if (this.viewReady && this.loadedGender !== null && this.loadedGender !== this.gender) {
      this.teardownScene();
      this.loading = true;
      this.progress = 0;
      void this.init();
      return;
    }
    if (this.scene) {
      this.applyState(); this.resize();
      // 仅当前系统模式下切换系统必须重新取景，否则相机停留在上一器官近景、新系统在画外呈空白
      if (this.onlySystem && this.selected !== this.prevSelected) this.focusSystem();
    }
    this.prevSelected = this.selected;
  }

  ngOnDestroy(): void {
    this.disposed = true;
    this.generation++;
    this.teardownScene();
  }

  private teardownScene(): void {
    this.tearingDown = true;
    this.resizeObserver?.disconnect();
    this.controls?.dispose();
    if (this.scene) {
      this.scene.traverse((obj: any) => {
        obj.geometry?.dispose?.();
        const mats = Array.isArray(obj.material) ? obj.material : obj.material ? [obj.material] : [];
        mats.forEach((m: any) => m.dispose?.());
      });
    }
    this.renderer?.dispose();
    this.renderer?.forceContextLoss?.();
    this.renderer?.domElement?.remove();
    this.meshes.clear();
    this.scene = null;
    this.renderer = null;
    this.controls = null;
    this.tearingDown = false;
  }

  private async init(): Promise<void> {
    const gen = ++this.generation;
    try {
      const [THREE, { GLTFLoader }, { OrbitControls }, { MeshoptDecoder }] = await Promise.all([
        import('three'),
        import('three/addons/loaders/GLTFLoader.js'),
        import('three/addons/controls/OrbitControls.js'),
        import('three/addons/libs/meshopt_decoder.module.js'),
      ]);
      if (this.disposed || gen !== this.generation) return;
      this.three = THREE;

      const url = modelUrlForGender(this.gender);
      const female = this.gender === '女';
      const [buffer, catalogColors, supplements] = await Promise.all([
        fetchModel(url, (pct) => { if (gen === this.generation) this.progress = pct; }),
        this.loadCatalogColors(),
        // 补充模型（肺叶/肝肾血管）失败不阻断基础模型，界面明示
        Promise.all(ANATOMY_SUPPLEMENTS.map(async (sup) => {
          try {
            return { sup, buffer: await fetchModel(female ? sup.urlFemale : sup.urlMale, () => {}) };
          } catch { return { sup, buffer: null as ArrayBuffer | null }; }
        })),
      ]);
      if (this.disposed || gen !== this.generation) return;

      const loader = new GLTFLoader();
      loader.setMeshoptDecoder(MeshoptDecoder);
      const parse = (buf: ArrayBuffer) => new Promise<any>((resolve, reject) =>
        loader.parse(buf.slice(0), '', resolve, reject));
      const gltf: any = await parse(buffer);
      if (this.disposed || gen !== this.generation) return;

      this.loadedGender = this.gender;
      this.setupScene(THREE, OrbitControls);
      this.adoptModel(gltf.scene, catalogColors);
      this.supplementFailed = false;
      for (const { sup, buffer: supBuffer } of supplements) {
        if (!supBuffer) { this.supplementFailed = true; continue; }
        try {
          const supGltf: any = await parse(supBuffer);
          if (this.disposed || gen !== this.generation) return;
          this.adoptSupplement(supGltf.scene, sup, female);
        } catch { this.supplementFailed = true; }
      }
      this.loading = false;
      this.applyState();
      this.resetView();
    } catch (e) {
      if (!this.disposed && gen === this.generation) {
        this.loading = false;
        this.failed.emit(e instanceof Error ? e.message : '三维模型加载失败');
      }
    }
  }

  private async loadCatalogColors(): Promise<Map<string, string>> {
    const colors = new Map<string, string>();
    try {
      const res = await fetch('assets/anatomy/catalog.json');
      if (res.ok) {
        const catalog = (await res.json()) as { key: string; color?: string }[];
        for (const entry of catalog) if (entry.color) colors.set(entry.key, entry.color);
      }
    } catch { /* catalog 仅提供建议色，失败时用图层色，不阻断模型 */ }
    return colors;
  }

  private setupScene(THREE: any, OrbitControls: any): void {
    const el = this.stage.nativeElement;
    this.renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.localClippingEnabled = true;
    el.appendChild(this.renderer.domElement);

    this.scene = new THREE.Scene();
    this.camera = new THREE.PerspectiveCamera(38, 1, 0.01, 50);
    this.scene.add(new THREE.HemisphereLight(0xffffff, 0xdfe8f2, 1.15));
    const key = new THREE.DirectionalLight(0xffffff, 1.6);
    key.position.set(1.6, 2.4, 2.2);
    this.scene.add(key);
    const fill = new THREE.DirectionalLight(0xeaf2fd, 0.55);
    fill.position.set(-2, 1, -1.6);
    this.scene.add(fill);

    this.clipPlane = new THREE.Plane(new THREE.Vector3(0, 0, -1), 0.4);
    this.raycaster = new THREE.Raycaster();

    this.controls = new OrbitControls(this.camera, this.renderer.domElement);
    this.controls.enableDamping = false; // 按需渲染：交互变化才重绘，不常驻 RAF
    this.controls.minDistance = 0.5;
    this.controls.maxDistance = 6;
    this.controls.addEventListener('change', () => this.render());

    const canvas = this.renderer.domElement as HTMLCanvasElement;
    canvas.addEventListener('pointerdown', (e) => { this.downAt = { x: e.clientX, y: e.clientY }; });
    canvas.addEventListener('pointerup', (e) => {
      if (!this.downAt) return;
      const moved = Math.hypot(e.clientX - this.downAt.x, e.clientY - this.downAt.y);
      this.downAt = null;
      if (moved < 5) this.pick(e);
    });
    const ownRenderer = this.renderer;
    canvas.addEventListener('webglcontextlost', (e) => {
      e.preventDefault();
      // 主动销毁旧渲染器（切换性别/组件销毁）也会触发此事件，只认当前渲染器的丢失
      if (!this.disposed && this.renderer === ownRenderer) this.failed.emit('三维渲染上下文丢失');
    });

    this.resizeObserver = new ResizeObserver(() => this.resize());
    this.resizeObserver.observe(el);
    this.resize();
  }

  private adoptModel(root: any, catalogColors: Map<string, string>): void {
    const THREE = this.three;
    for (const group of root.children) {
      const layer = String(group.name || '');
      group.traverse((obj: any) => {
        if (!obj.isMesh) return;
        const name = String(obj.name || '');
        const color = catalogColors.get(name)
          ?? ANATOMY_LAYERS.find((l) => l.key === layer)?.color
          ?? '#c9a294';
        obj.material = new THREE.MeshStandardMaterial({
          color: new THREE.Color(color),
          roughness: 0.72,
          metalness: 0.02,
          transparent: true,
          side: THREE.DoubleSide, // 部分器官面朝向内翻，单面会被剔除（如肺）；剖切时也能看到内壁
        });
        if (!this.meshes.has(name)) {
          this.meshes.set(name, obj);
          this.meshLayer.set(name, layer);
          this.baseColors.set(name, color);
        }
      });
    }
    this.scene.add(root);
  }

  /**
   * 补充模型接入：几何为上游原样，对位变换（registry 配置）在此应用到 mesh 节点。
   * 与基础模型同名 mesh 不覆盖；血管补充与合并血管 mesh 空间重合，
   * 用 polygonOffset 避免共面闪烁。
   */
  private adoptSupplement(root: any, sup: AnatomySupplement, female: boolean): void {
    const THREE = this.three;
    const structureColor = new Map<string, string>();
    for (const key of Object.keys(ANATOMY_SYSTEMS) as AnatomySystemKey[]) {
      for (const s of ANATOMY_SYSTEMS[key].structures) structureColor.set(s.mesh, s.color);
    }
    root.traverse((obj: any) => {
      if (!obj.isMesh) return;
      const name = String(obj.name || '');
      if (this.meshes.has(name)) return;
      const override = sup.meshTransforms?.[name];
      const t = override ? (female ? override.female : override.male)
        : (female ? sup.transformFemale : sup.transformMale);
      obj.position.set(t.position[0], t.position[1], t.position[2]);
      obj.rotation.set(t.rotationX ?? 0, 0, 0);
      if (Array.isArray(t.scale)) obj.scale.set(t.scale[0], t.scale[1], t.scale[2]);
      else obj.scale.setScalar(t.scale);
      const color = structureColor.get(name) ?? sup.extraColors?.[name]
        ?? ANATOMY_LAYERS.find((l) => l.key === sup.layer)?.color ?? '#c9a294';
      obj.material = new THREE.MeshStandardMaterial({
        color: new THREE.Color(color),
        roughness: 0.72,
        metalness: 0.02,
        transparent: true,
        side: THREE.DoubleSide,
        polygonOffset: true,
        polygonOffsetFactor: -2,
        polygonOffsetUnits: -2,
      });
      this.meshes.set(name, obj);
      this.meshLayer.set(name, sup.layer);
      this.baseColors.set(name, color);
    });
    this.scene.add(root);
  }

  /** 按当前系统/状态/图层/透明度/剖切统一刷新可见性与高亮 */
  private applyState(): void {
    if (!this.scene) return;
    const THREE = this.three;
    const selectedKey = isAnatomySystemKey(this.selected) ? this.selected : null;
    const statusByKey = new Map(this.organs.map((o) => [o.key, normalizeStatus(o.status)]));
    const systemMeshes = new Set(selectedKey ? ANATOMY_SYSTEMS[selectedKey].structures.map((s) => s.mesh) : []);

    for (const [name, mesh] of this.meshes) {
      const layer = this.meshLayer.get(name) as AnatomyLayerKey;
      const owner = MESH_TO_SYSTEM[name]?.system;
      const inSystem = systemMeshes.has(name);
      let visible = this.layerOn[layer] !== false;
      if (this.onlySystem && selectedKey && !inSystem) visible = false;
      if (this.hiddenMeshes.has(name)) visible = false;
      // 选中系统时其结构必须可见（即使图层开关关着，如膈肌在肌肉层）
      if (inSystem && !this.hiddenMeshes.has(name)) visible = true;
      mesh.visible = visible;

      const mat = mesh.material;
      const base = new THREE.Color(this.baseColors.get(name));
      let opacity = STRUCTURE_OPACITY.get(name) ?? 1;
      if (layer === 'skin') opacity = this.skinOpacity / 100;
      else if (selectedKey && !inSystem && !this.onlySystem) opacity = Math.min(opacity, 0.16); // 非当前系统退为背景
      mat.opacity = opacity;
      mat.depthWrite = opacity > 0.6;
      mat.color.copy(base);
      mat.emissive = new THREE.Color(0x000000);
      mat.emissiveIntensity = 1;

      if (owner && statusByKey.has(owner)) {
        const status = statusByKey.get(owner)!;
        // 状态色全系统生效（不只选中系统），选中时加强；资料不足中性灰，绝不显正常绿
        if (status === 'review_required') {
          mat.emissive = new THREE.Color(STATUS_HIGHLIGHT.review_required);
          mat.emissiveIntensity = inSystem ? 0.38 : 0.24;
        } else if (status === 'no_observed_trigger') {
          mat.emissive = new THREE.Color(STATUS_HIGHLIGHT.no_observed_trigger);
          mat.emissiveIntensity = inSystem ? 0.18 : 0.1;
        } else if (status === 'unknown') {
          mat.color.lerp(new THREE.Color(STATUS_HIGHLIGHT.unknown), inSystem ? 0.55 : 0.35);
        }
      }
      if (name === this.pickedMesh) {
        mat.emissive = new THREE.Color('#1e6fd9');
        mat.emissiveIntensity = 0.45;
      }
      mat.clippingPlanes = this.clipping ? [this.clipPlane] : null;
      mat.needsUpdate = true;
    }
    this.render();
  }

  private pick(e: PointerEvent): void {
    const canvas = this.renderer.domElement as HTMLCanvasElement;
    const rect = canvas.getBoundingClientRect();
    const pointer = new this.three.Vector2(
      ((e.clientX - rect.left) / rect.width) * 2 - 1,
      -((e.clientY - rect.top) / rect.height) * 2 + 1,
    );
    this.raycaster.setFromCamera(pointer, this.camera);
    const visible = [...this.meshes.values()].filter(
      (m) => m.visible && MESH_TO_SYSTEM[String(m.name)] && m.material.opacity > 0.3,
    );
    const hit = this.raycaster.intersectObjects(visible, false)[0];
    if (!hit) {
      if (this.pickedMesh) { this.pickedMesh = ''; this.pickedLabel = ''; this.applyState(); this.select.emit(null); }
      return;
    }
    const name = String(hit.object.name);
    if (name === this.pickedMesh) { // 再次点击取消
      this.pickedMesh = '';
      this.pickedLabel = '';
      this.applyState();
      this.select.emit(null);
      return;
    }
    const owner = MESH_TO_SYSTEM[name];
    this.pickedMesh = name;
    this.pickedLabel = owner.label;
    this.applyState();
    this.select.emit({ system: owner.system, mesh: name, label: owner.label });
  }

  setView(view: 'front' | 'back' | 'left' | 'right'): void {
    if (!this.camera) return;
    const target = { x: 0, y: 0.9, z: 0 };
    const dist = 3.0; // FOV38 下人体高约占画布 88%，旋转不裁切
    const pos = {
      front: [0, 0.94, dist], back: [0, 0.94, -dist],
      left: [-dist, 0.94, 0], right: [dist, 0.94, 0],
    }[view];
    this.camera.position.set(pos[0], pos[1], pos[2]);
    this.controls.target.set(target.x, target.y, target.z);
    this.controls.update();
    this.render();
  }

  resetView(): void {
    this.mechanismMode = false;
    this.onlySystem = false;
    this.hiddenMeshes.clear();
    this.pickedMesh = '';
    this.pickedLabel = '';
    this.skinOpacity = 18;
    this.clipping = false;
    this.clipPos = 0;
    this.layerOn = { skin: true, muscles: false, skeleton: false, organs: true, vessels: true, nerves: true };
    this.setView('front');
    this.applyState();
  }

  setOnlySystem(only: boolean): void {
    this.onlySystem = only;
    this.applyState();
    if (only) this.focusSystem(); else this.setView('front');
  }

  /** 仅当前系统时按器官包围盒取景，保证器官足够大可辨认 */
  private focusSystem(): void {
    if (!this.camera || !isAnatomySystemKey(this.selected)) return;
    const THREE = this.three;
    const box = new THREE.Box3();
    for (const s of ANATOMY_SYSTEMS[this.selected].structures) {
      const mesh = this.meshes.get(s.mesh);
      if (mesh) box.expandByObject(mesh);
    }
    if (box.isEmpty()) return;
    const center = box.getCenter(new THREE.Vector3());
    const size = box.getSize(new THREE.Vector3());
    const fitHeight = Math.max(size.y, size.x / Math.max(this.camera.aspect, 0.5));
    const dist = fitHeight / (2 * Math.tan((this.camera.fov * Math.PI) / 360)) * 1.3 + 0.05;
    this.controls.target.copy(center);
    this.camera.position.set(center.x, center.y, center.z + dist);
    this.controls.update();
    this.render();
  }
  toggleLayer(key: AnatomyLayerKey): void { this.layerOn[key] = !this.layerOn[key]; this.applyState(); }
  setSkinOpacity(value: string): void { this.skinOpacity = Number(value); this.applyState(); }
  setClipping(on: boolean): void { this.clipping = on; this.applyClip(); }
  setClipPos(value: string): void { this.clipPos = Number(value); this.applyClip(); }

  private applyClip(): void {
    if (this.clipPlane) this.clipPlane.constant = 0.4 - this.clipPos / 100;
    this.applyState();
  }

  hidePicked(): void {
    if (!this.pickedMesh) return;
    this.hiddenMeshes.add(this.pickedMesh);
    this.pickedMesh = '';
    this.pickedLabel = '';
    this.applyState();
  }

  restoreHidden(): void { this.hiddenMeshes.clear(); this.applyState(); }

  private resize(): void {
    if (!this.renderer) return;
    const el = this.stage.nativeElement;
    const width = Math.max(el.clientWidth, 200);
    const height = Math.max(el.clientHeight, 260);
    this.renderer.setSize(width, height);
    this.camera.aspect = width / height;
    this.camera.updateProjectionMatrix();
    this.render();
  }

  private render(): void {
    if (this.renderer && this.scene && this.camera) this.renderer.render(this.scene, this.camera);
  }
}
