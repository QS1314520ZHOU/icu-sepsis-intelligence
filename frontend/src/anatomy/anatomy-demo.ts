import { CommonModule } from '@angular/common';
import { Component } from '@angular/core';
import { Anatomy3DViewer } from './anatomy-3d-viewer';
import { ANATOMY_SYSTEMS, ANATOMY_SYSTEM_KEYS } from './anatomy-structure-registry';
import type { AnatomyOrganState, AnatomyPick } from './anatomy-types';

/** 离线验收演示页（模拟数据）：/anatomy-demo，无后端、无外网请求即可验证 3D 与六系统交互。 */
@Component({
  selector: 'anatomy-demo',
  standalone: true,
  imports: [CommonModule, Anatomy3DViewer],
  template: `
    <main class="demo">
      <header>
        <h1>六大系统三维解剖 · 演示</h1>
        <span class="tag">模拟数据</span>
        <span class="spacer"></span>
        <button type="button" [class.on]="gender === '男'" (click)="setGender('男')">男性模型</button>
        <button type="button" [class.on]="gender === '女'" (click)="setGender('女')">女性模型</button>
      </header>
      <div class="layout">
        <nav aria-label="六大系统">
          <button type="button" *ngFor="let organ of organs" [class.on]="selected === organ.key"
            [attr.data-state]="organ.status" (click)="selected = organ.key">
            <span>{{ organ.label }}</span><b>{{ statusText(organ.status) }}</b>
          </button>
        </nav>
        <section>
          @if (!failed) {
            <anatomy-3d-viewer [organs]="organs" [selected]="selected" [gender]="gender"
              (select)="onPick($event)" (failed)="failed = $event" />
          } @else {
            <p role="alert">三维模型加载失败：{{ failed }}</p>
          }
        </section>
        <aside>
          <h2>{{ currentLabel }}</h2>
          <p>状态：{{ statusText(currentStatus) }}</p>
          <p *ngIf="picked">已选器官：{{ picked }}</p>
          <p class="note">演示页使用模拟状态验证交互；临床页面中状态来自后端多器官评估，资料不足显示为中性灰。</p>
        </aside>
      </div>
    </main>`,
  styles: [`
    .demo{max-width:1280px;margin:0 auto;padding:18px;font-family:"Microsoft YaHei UI","Microsoft YaHei",sans-serif;color:#1f2a37;font-size:13px}
    header{display:flex;gap:10px;align-items:center;margin-bottom:14px}
    h1{font-size:16px;font-weight:600;margin:0}
    h2{font-size:14px;font-weight:600;margin:0 0 8px}
    .tag{background:#eaf2fd;color:#1e6fd9;border-radius:4px;padding:2px 8px;font-size:12px}
    .spacer{flex:1}
    header button,nav button{border:1px solid #cfddef;background:#fff;border-radius:4px;padding:5px 12px;font-weight:500;cursor:pointer;font-size:13px}
    header button.on{background:#eaf2fd;border-color:#1e6fd9;color:#1e6fd9}
    .layout{display:grid;grid-template-columns:170px minmax(0,1fr) 230px;gap:16px;align-items:start}
    nav{display:grid;gap:7px}
    nav button{display:flex;justify-content:space-between;text-align:left;padding:9px 11px}
    nav button.on{outline:2px solid #aec2ee}
    nav button b{font-weight:500;font-size:12px;color:#526783}
    nav button[data-state=review_required]{background:#fff9ee;border-color:#ead9bc;border-left:3px solid #e8901c}
    nav button[data-state=review_required] b{color:#b96a08}
    nav button[data-state=no_observed_trigger]{background:#f4faf7;border-color:#d7e9df;border-left:3px solid #1a9c5b}
    nav button[data-state=no_observed_trigger] b{color:#1c7a47}
    nav button[data-state=unknown]{border-left:3px solid #c3cedd}
    nav button[data-state=unknown] b{color:#78869a}
    aside{border:1px solid #d6e2f0;border-radius:6px;padding:14px;background:#fff}
    .note{color:#64788d;line-height:1.6}
    @media(max-width:900px){.layout{grid-template-columns:1fr}nav{grid-template-columns:repeat(3,1fr)}}
  `],
})
export class AnatomyDemo {
  gender = '男';
  selected = 'circulatory';
  picked = '';
  failed = '';
  organs: AnatomyOrganState[] = ANATOMY_SYSTEM_KEYS.map((key) => ({
    key,
    label: ANATOMY_SYSTEMS[key].label,
    status: key === 'circulatory' || key === 'respiratory' ? 'review_required'
      : key === 'renal' || key === 'coagulation' ? 'no_observed_trigger' : 'unknown',
  }));

  get currentLabel(): string {
    return this.organs.find((o) => o.key === this.selected)?.label ?? '';
  }
  get currentStatus(): string {
    return this.organs.find((o) => o.key === this.selected)?.status ?? 'unknown';
  }
  statusText(status: string): string {
    return status === 'review_required' ? '需复核' : status === 'no_observed_trigger' ? '未触发' : '资料不足';
  }
  setGender(gender: string): void {
    if (this.gender !== gender) { this.gender = gender; this.failed = ''; }
  }
  onPick(pick: AnatomyPick | null): void {
    this.picked = pick ? pick.label : '';
    if (pick) this.selected = pick.system;
  }
}
