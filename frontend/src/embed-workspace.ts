import {UserMessageError} from './user-message-error';
import {TimelineWorkspace} from './timeline-workspace';
import {BundleWorkspace} from './bundle-workspace';
import {EvidenceWorkspace} from './evidence-workspace';
import {PatientAssistant} from './patient-assistant';
import { WardBoard } from './ward-board';
import { DepartmentScreening } from './department-screening';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, OnInit, OnDestroy, ViewChild, ViewEncapsulation } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { Alert, Api, Envelope, Page, Patient, Task, errorMessage } from './api';
import { UiIcon } from './ui-icon';
import { Alerts } from './pages/alerts';
import { SepsisPanel, SepsisStatus } from './sepsis-panel';
import { namespace, trustedMessage } from './embed-protocol';
import { uuid4 } from './uuid';
import {
  extractSmartCareContext,
  isIframe,
  resolveParentOrigin,
  sendSmartCareReady,
  sendSepsisStatus,
  type SmartCarePatient,
  hostAccountRole,
} from './smartcare-protocol';

const VIEW_AS_KEY = 'sepsis.viewAs';

interface Session {
  accessToken: string;
  expiresAt: string;
  username: string;
  roles: string[];
  patientId: string;
  encounterId: string;
  department: string;
}

interface HostPatientSession extends Session {
  hisPid?: string | null;
}

@Component({
  standalone: true,
  encapsulation: ViewEncapsulation.None,
  styleUrl: './workspace.css',
  imports: [CommonModule, Alerts, SepsisPanel, UiIcon, WardBoard, DepartmentScreening, TimelineWorkspace, BundleWorkspace, EvidenceWorkspace, PatientAssistant],
  template: ` <main class="icu-embed">
    <!-- 等待宿主 -->
    <section class="icu-embed-wait" *ngIf="!patient && !loading">
      <div class="wait-box">
        <div class="wait-title">等待患者</div>
        <p class="wait-sub">请在宿主系统左侧选择患者</p>
        <p class="wait-err" *ngIf="error">{{ error }}</p>
      </div>
    </section>

    <!-- 切换患者中：半透明遮罩，不清空已有界面结构 -->
    <section class="icu-embed-wait loading" *ngIf="!patient && loading">
      <div class="wait-box">
        <div class="spinner"></div>
        <div class="wait-title">加载患者…</div>
      </div>
    </section>

    <ng-container *ngIf="patient as p">
      <div class="icu-patient-context"><header class="icu-patient-bar">
        <div class="icu-patient-left" *ngIf="view !== 'screening' && view !== 'ward'">
          <span class="bed-badge">{{ p.bed || '--' }}</span>
          <span class="name">{{ p.label }}</span>
          <span class="meta">{{ mrn }}</span>
          <span class="meta" *ngIf="gender">{{ gender }}</span>
          <span class="icu-context-kind">{{ p.simulated ? '模拟患者' : '当前患者' }}</span>
        </div>
        <div class="icu-patient-left" *ngIf="view === 'screening' || view === 'ward'">
          <span class="name">{{ view === 'screening' ? '科室筛查' : '科室质控' }}</span>
          <span class="meta">全科视角</span>
        </div>
        <div class="icu-patient-right">
          <button class="workspace-ai-toggle" *ngIf="canAssist" [attr.aria-expanded]="aiOpen" (click)="aiOpen=!aiOpen">AI 辅助</button>
          <span class="icu-viewas segmented" role="group" aria-label="界面视图" title="只改变显示内容，不改变权限">
            <button type="button" [class.selected]="!api.nurseView" (click)="setViewAs('doctor')">医生视图</button>
            <button type="button" [class.selected]="api.nurseView" (click)="setViewAs('nurse')">护士视图</button>
          </span>
        </div>
      </header>

      <nav class="icu-tabs" aria-label="当前患者工作区">
        <button
          *ngFor="let t of visibleTabs"
          [class.active]="view === t.key"
          [class.dept-tab]="t.group === 'dept'"
          [attr.aria-current]="view === t.key ? 'page' : null"
          (click)="recordsPanel='evidence'; trendInitialHours=12; setView(t.key)"
        >
          <ui-icon [name]="tabIcon(t.key)"/>{{ t.label }}<span class="icu-tab-badge" *ngIf="t.key === 'alerts' && pendingAlerts">{{ pendingAlerts }}</span><span class="icu-tab-badge task" *ngIf="t.key === 'bundle' && pendingTasks">{{ pendingTasks }}</span>
        </button>
      </nav></div>

      <p class="icu-error" role="alert" *ngIf="error">{{ error }}</p>

      <section class="icu-body workspace-body" [class.with-assistant]="canAssist && aiOpen">
       <div class="workspace-main">
        @if(view==='risk'){@defer(on immediate){<sepsis-panel [patientId]="p.id" [encounterId]="p.encounterId" [gender]="gender" [overviewOnly]="true" (openBundle)="setView('bundle')" (openAssistant)="aiOpen=true" (status)="onStatus($event)"
          (openTrends)="openTrendHistory()" (openEvidence)="openRecords()" (openAlerts)="setView('alerts')" (openTasks)="openTasksView()" />}}
        @if(view==='trends'){@defer(on immediate){<timeline-workspace [patientId]="p.id" [encounterId]="p.encounterId" (openEvidence)="openRecords()"/>}}
        @if(view==='records'){@defer(on immediate){<evidence-workspace [patientId]="p.id" [encounterId]="p.encounterId"/>}}
        @if(view==='bundle'){@defer(on immediate){<bundle-workspace [patientId]="p.id" [encounterId]="p.encounterId" (openEvidence)="openRecords()" (changed)="refreshStatus()"/>}}
        @if(view==='screening'){@defer(on immediate){<department-screening/>}}
        @if (view === 'ward') { @defer (on immediate) { <ward-board [currentPatientId]="p.id" /> } @placeholder { <p role="status">正在载入科室质控…</p> } }
        <ng-container *ngIf="view === 'alerts'">
          <header class="workspace-heading action-heading"><div><h1>预警处理</h1></div></header>
          <patient-alerts [embedded]="true" [patientId]="p.id" (openEvidence)="openRecords()" (changed)="refreshStatus()" />
        </ng-container>
       </div>
       @if(canAssist && aiOpen){@defer(on immediate){<aside class="workspace-assistant"><patient-assistant [patientId]="p.id" [encounterId]="p.encounterId" (close)="aiOpen=false" (notesRequested)="openRecords()"/></aside>}}
      </section>
    </ng-container>

    <div class="icu-loading-mask" *ngIf="patient && loading" aria-hidden="true">
      <div class="spinner"></div>
    </div>
  </main>`,
})
export class EmbedWorkspace implements OnInit, OnDestroy {
  aiOpen = false;
  get canAssist(){return !this.api.nurseView && (this.api.has('DOCTOR') || this.api.has('NURSE'));}
  trendInitialHours=12;
  recordsPanel: 'trends' | 'evidence' = 'evidence';
  pendingAlerts = 0;
  pendingTasks = 0;
  openTrendHistory(){this.setView('trends');}
  openRecords(){this.trendInitialHours=12;this.recordsPanel='evidence';this.setView('records');}
  openTasksView(){if(this.dirty()||this.busy()){this.error='请先完成或取消当前操作。';return;}this.setView('bundle');}
  tabIcon(key:string) { return ({risk:'activity',records:'file',trends:'chart',bundle:'clipboard',alerts:'bell',ward:'chart',screening:'activity'} as Record<string,string>)[key] || 'file'; }
  /** Status for the host's own patient list/badge. Counts that failed to load are sent as null, never 0. */
  onStatus(s: SepsisStatus) {
    if (!this.patient || s.patientId !== this.patient.id) return;
    this.lastStatus = s;
    this.pendingAlerts = s.pendingAlerts || 0;
    this.pendingTasks = s.pendingTasks || 0;
    this.postStatus();
  }
  async refreshStatus() {
    const p = this.patient; if (!p) return; const generation = this.generation;
    const [a, t] = await Promise.allSettled([
      this.api.get<Page<Alert>>('/alerts?status=pending&size=1'),
      this.api.get<Page<Task>>('/bundles/tasks?metric=pending&patientId=' + encodeURIComponent(p.id) + '&size=1'),
    ]);
    if (generation !== this.generation || this.patient?.id !== p.id) return;
    this.onStatus({ ...(this.lastStatus || { patientId: p.id, level: 'unknown', summary: '' }), patientId: p.id,
      pendingAlerts: a.status === 'fulfilled' ? a.value.total : null, pendingTasks: t.status === 'fulfilled' ? t.value.total : null });
  }
  private lastStatus: SepsisStatus | null = null;
  private postStatus() {
    const s = this.lastStatus, origin = this.appliedOrigin;
    if (!s || !origin || !isIframe()) return;
    if (this.protocol === 'smartcare') sendSepsisStatus(s, origin);
    else this.send(origin, 'STATUS', undefined, s);
  }
  private protocol: 'smartcare' | 'secure' = 'smartcare';
  api = inject(Api);
  http = inject(HttpClient);
  @ViewChild(Alerts) alerts?: Alerts;
  channel = uuid4();
  origins: string[] = [];
  patient: Patient | null = null;
  hostPatientId = '';
  hostGender = '';
  view = 'risk';
  loading = false;
  error = '';
  private generation = 0;
  private timer?: ReturnType<typeof setTimeout>;
  private appliedOrigin = '';
  private parentOrigin = resolveParentOrigin();
  private handshakeTimer?: ReturnType<typeof setInterval>;
  private handshakeTried = 0;
  private applying = false;
  tabs = [
    { key: 'risk', label: '概览', group: 'patient' },
    { key: 'trends', label: '组合趋势', group: 'patient' },
    { key: 'records', label: '病程与依据', group: 'patient' },
    { key: 'bundle', label: 'Bundle 复核', group: 'patient' },
    { key: 'alerts', label: '预警处理', group: 'patient' },
    { key: 'screening', label: '科室筛查', group: 'dept' },
    { key: 'ward', label: '科室质控', group: 'dept' },
  ];
  /** The department board is for doctors / quality staff (director view); nurses keep the three patient tabs. */
  get visibleTabs() { return this.tabs.filter(t => t.key==='screening' ? (this.api.has('DOCTOR') || this.api.has('QUALITY') || this.api.has('NURSE')) : t.key==='ward' ? ((this.api.has('DOCTOR') || this.api.has('QUALITY')) && !this.api.nurseView) : true); }
  /** 护士 / 医生视图：本机记住手动选择；未选择时按宿主登录账号（如「渝中(护士)」）推断。 */
  private viewAsKey = VIEW_AS_KEY;
  setViewAs(v: 'doctor' | 'nurse') {
    this.api.viewAs = v;
    try { localStorage.setItem(this.viewAsKey, v); } catch { /* private mode */ }
    if (v === 'nurse' && this.view === 'ward') this.view = 'risk';
  }
  /** 手动选择按宿主账号分别记住：同一工作站换人登录不会沿用上一位的视图。 */
  private applyViewAs(account: unknown) {
    let id = '';
    try { id = account == null ? '' : typeof account === 'string' ? account : JSON.stringify(account); } catch { id = ''; }
    let h = 0; for (let i = 0; i < id.length; i++) h = (h * 31 + id.charCodeAt(i)) | 0;
    this.viewAsKey = id ? VIEW_AS_KEY + ':' + (h >>> 0).toString(36) : VIEW_AS_KEY;
    let stored: string | null = null;
    try { stored = localStorage.getItem(this.viewAsKey); } catch { /* ignore */ }
    const hostRole = hostAccountRole(account);
    this.api.viewAs = stored === 'nurse' || stored === 'doctor' ? stored : hostRole === 'nurse' ? 'nurse' : 'doctor';
    if (this.api.nurseView && this.view === 'ward') this.view = 'risk';
  }
  private listener = (event: MessageEvent) => void this.receive(event);

  get mrn(): string {
    return this.hostMrn || '';
  }
  get gender(): string {
    return this.hostGender || '';
  }
  private hostMrn = '';

  ngOnInit() {
    this.api.logout();
    void this.start();
  }

  async start() {
    try {
      // Server never enumerates configured origins; it only confirms our own parent origin.
      const c = (
        await firstValueFrom(
          this.http.get<Envelope<{ parentOriginAllowed: boolean }>>(
            '/embed-api/config?parentOrigin=' + encodeURIComponent(this.parentOrigin),
          ),
        )
      ).data;
      this.origins = c.parentOriginAllowed ? [this.parentOrigin] : [];
    } catch {
      this.origins = [];
    }
    if (!isIframe()) {
      this.error = '请从宿主系统打开本模块。';
      return;
    }
    window.addEventListener('message', this.listener);
    this.startSmartCareHandshake();
  }

  private startSmartCareHandshake() {
    const tryOnce = () => {
      if (this.patient) {
        this.stopHandshake();
        return;
      }
      if (this.parentOrigin !== '*' && (!this.origins.length || this.origins.includes(this.parentOrigin))) {
        sendSmartCareReady(this.parentOrigin);
        // Both adapters use the same iframe; preserve the included demo-host handshake.
        if (this.origins.includes(this.parentOrigin)) this.send(this.parentOrigin, 'READY');
      } else { this.error = '请配置明确的宿主来源 parentOrigin 后重新打开。'; }
      this.handshakeTried += 1;
      if (this.handshakeTried >= 5) this.stopHandshake();
    };
    tryOnce();
    this.handshakeTimer = setInterval(tryOnce, 2500);
  }

  private stopHandshake() {
    if (this.handshakeTimer) {
      clearInterval(this.handshakeTimer);
      this.handshakeTimer = undefined;
    }
  }

  private send(origin: string, type: string, requestId?: string, payload: unknown = {}) {
    window.parent.postMessage(
      { namespace, version: 1, type, channel: this.channel, requestId, payload },
      origin,
    );
  }

  private revoke() {
    if (this.api.scheme === 'Bearer' && this.api.token) {
      void firstValueFrom(
        this.http.post(
          '/embed-api/revoke',
          {},
          { headers: { Authorization: 'Bearer ' + this.api.token } },
        ),
      ).catch(() => {});
    }
  }

  private dirty() {
    return this.api.aiDrafts.size > 0 || this.api.icu05ReviewDirty || !!this.alerts?.selected;
  }

  private busy() {
    return this.api.icu05ReviewBusy || !!this.alerts?.busy;
  }

  setView(v: string) {
    if (this.dirty() || this.busy()) {
      this.error = '请先完成或取消当前操作。';
      return;
    }
    this.error = '';
    this.view = v;
  }

  async receive(event: MessageEvent) {
    const smartCare = extractSmartCareContext(event);
    if (smartCare) {
      // Message routing only, not a second login: only the designated parent may select a patient.
      if (event.source !== window.parent || event.origin !== this.parentOrigin ||
          (this.origins.length > 0 && !this.origins.includes(event.origin))) return;
      await this.applySmartCare(event, smartCare);
      return;
    }
    const m = trustedMessage(event, window.parent, this.origins, this.channel);
    if (!m) return;
    await this.applySecureContext(event, m);
  }

  private async applySmartCare(event: MessageEvent, msg: { patient?: SmartCarePatient | null; account?: unknown; token?: unknown }) {
    this.applyViewAs(msg.account);
    const hostPatient = msg.patient || {};
    const patientId = String(hostPatient.id || '').trim();
    if (!patientId) {
      if (this.dirty() || this.busy()) { this.error = '请先完成或取消当前操作，再清空患者。'; return; }
      ++this.generation; this.revoke(); this.api.logout(); this.patient = null;
      this.hostMrn = ''; this.hostGender = ''; this.loading = false; this.applying = false;
      clearTimeout(this.timer); return;
    }
    if (!/^[a-fA-F0-9]{24}$/.test(patientId)) { this.error='宿主患者标识格式无效，未切换患者。'; return; }
    if (this.dirty() || this.busy()) {
      this.error = '请先完成或取消当前操作，再切换患者。';
      return;
    }
    // The newest selection wins. A new parent message invalidates any slower pending response.
    this.applying = true;
    const generation = ++this.generation;
    const samePatient = this.patient?.id === patientId;
    if (!samePatient) {
      this.patient = null;
      this.revoke();
      this.api.logout();
    }
    this.error = '';
    this.loading = true;
    clearTimeout(this.timer);
    this.appliedOrigin = event.origin;
    this.hostMrn = String(hostPatient.mrn || '').trim();
    this.hostGender = String(hostPatient.genderStr || hostPatient.gender || '').trim();
    if (this.hostGender === 'Male' || this.hostGender === 'M' || this.hostGender === '1')
      this.hostGender = '男';
    if (this.hostGender === 'Female' || this.hostGender === 'F' || this.hostGender === '2')
      this.hostGender = '女';
    try {
      const s = (
        await firstValueFrom(
          this.http.post<Envelope<HostPatientSession>>(
            '/embed-api/host-context?parentOrigin=' + encodeURIComponent(event.origin),
            {
              patientId,
              // Account is only a layout hint; the server derives role from the signed host
              // ticket (token) when configured and refuses doctor/quality without one.
              account: hostAccountRole(msg.account) || 'nurse',
              token: typeof msg.token === 'string' ? msg.token : undefined,
            },
          ),
        )
      ).data;
      if (generation !== this.generation) return;
      this.api.scheme = 'Bearer';
      this.api.token = s.accessToken;
      this.api.user = s.username;
      this.api.roles = s.roles;
      const p = await this.api.get<Patient>('/patients/' + encodeURIComponent(s.patientId));
      if (generation !== this.generation) return;
      if (p.id !== patientId || p.encounterId !== s.encounterId) throw new UserMessageError('患者上下文不一致');
      this.patient = p; this.protocol = 'smartcare';
      if (!samePatient) { this.lastStatus = null; this.pendingAlerts = 0; this.pendingTasks = 0; }
      // 宿主选了患者就落到该患者概览；同患者上下文重复推送不重置当前视图。
      if (!samePatient) this.view = 'risk';
      this.stopHandshake();
      this.timer = setTimeout(
        () => {
          ++this.generation;
          this.patient = null;
          this.api.logout();
          this.error = '患者上下文已过期，请在宿主重新选择患者。';
          this.startSmartCareHandshake();
        },
        Math.max(0, Date.parse(s.expiresAt) - Date.now()),
      );
    } catch (e) {
      if (generation === this.generation) {
        this.api.logout();
        this.patient = null;
        this.error = errorMessage(e);
      }
    } finally {
      if (generation === this.generation) { this.loading = false; this.applying = false; }
    }
  }

  private async applySecureContext(
    event: MessageEvent,
    m: Awaited<ReturnType<typeof trustedMessage>>,
  ) {
    if (!m) return;
    if (this.dirty() || this.busy()) {
      this.send(event.origin, 'CONTEXT_REJECTED', m.requestId, { reason: 'UNSAVED_OR_BUSY' });
      return;
    }
    const generation = ++this.generation;
    this.patient = null;
    this.revoke();
    this.api.logout();
    this.error = '';
    this.loading = false;
    clearTimeout(this.timer);
    if (m.type === 'CLEAR_CONTEXT') {
      this.send(event.origin, 'CONTEXT_CLEARED', m.requestId);
      return;
    }
    this.loading = true;
    try {
      const body = { code: m.payload!.code, parentOrigin: event.origin, channel: this.channel };
      const s = (
        await firstValueFrom(this.http.post<Envelope<Session>>('/embed-api/exchange', body))
      ).data;
      if (generation !== this.generation) return;
      this.api.scheme = 'Bearer';
      this.api.token = s.accessToken;
      this.api.user = s.username;
      this.api.roles = s.roles;
      const p = await this.api.get<Patient>('/patients/' + encodeURIComponent(s.patientId));
      if (generation !== this.generation) return;
      if (p.id !== m.payload!.patientId || p.encounterId !== m.payload!.encounterId) throw new UserMessageError('患者上下文不一致');
      this.patient = p; this.protocol = 'secure'; this.lastStatus = null; this.pendingAlerts = 0; this.pendingTasks = 0;
      this.hostMrn = ''; this.hostGender = '';
      this.view = 'risk';
      this.timer = setTimeout(() => {
        ++this.generation; this.revoke(); this.patient = null; this.api.logout();
        this.error = '患者上下文已过期，请在宿主重新选择患者。';
        this.send(event.origin, 'AUTH_REQUIRED');
      }, Math.max(0, Date.parse(s.expiresAt) - Date.now()));
      this.appliedOrigin = event.origin;
      this.parentOrigin = event.origin;
      this.send(event.origin, 'CONTEXT_APPLIED', m.requestId, {
        patientId: p.id,
        encounterId: p.encounterId,
      });
    } catch (e) {
      if (generation === this.generation) {
        this.api.logout();
        this.patient = null;
        this.error = errorMessage(e);
        this.send(event.origin, 'CONTEXT_REJECTED', m.requestId, {
          reason: 'AUTH_OR_CONTEXT_INVALID',
        });
      }
    } finally {
      if (generation === this.generation) this.loading = false;
    }
  }

  ngOnDestroy() {
    ++this.generation;
    clearTimeout(this.timer);
    this.stopHandshake();
    window.removeEventListener('message', this.listener);
    this.revoke();
    this.api.logout();
  }
}
