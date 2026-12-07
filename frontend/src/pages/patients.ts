import { CommonModule } from '@angular/common';
import { Component, inject, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { text } from '../presentation';
import { Api, errorMessage, Page, Patient } from '../api';
@Component({
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  template: `<div class="pagehead">
      <div>
        <h1>患者风险列表</h1>
      </div>
      <div class="page-actions"><button type="button" (click)="load()" [disabled]="busy">刷新列表</button></div>
    </div>
    <section class="card">
      <div class="batch-summary" *ngIf="!search">{{ scanBusy ? '正在筛查 ' + organChecked + ' / ' + scanTotal : '已筛查 ' + organChecked }} · ARDS俯卧位筛查候选 {{ icu08Hits.length }} · 器官异常 {{ organHits.length }} · 未触发 {{ organNoTrigger }}<span *ngIf="organUnknown"> · 资料不足 {{ organUnknown }}</span><span *ngIf="organFailed"> · 读取失败 {{ organFailed }}</span></div>
      <form class="toolbar" (ngSubmit)="page = 0; load()">
        <label class="search-label"
          >患者 / 床位<input
            [(ngModel)]="search"
            name="search"
            placeholder="输入姓名或床位" /></label
        ><button class="primary" [disabled]="busy">查询</button
        ><span class="muted" *ngIf="!error">共 {{ total }} 位 · {{ api.user }}</span>
      </form>
      <p class="error" role="alert" *ngIf="error">{{ error }}</p>
      <p *ngIf="busy" aria-live="polite">正在加载患者…</p>
      <div class="tablewrap" *ngIf="!busy && !error">
        <table class="patient-worklist">
          <thead>
            <tr>
              <th>床位</th>
              <th>患者</th>
              <th>心率 <small>bpm</small></th>
              <th>平均动脉压 <small>mmHg</small></th>
              <th>乳酸 <small>mmol/L</small></th>
              <th>筛查</th>
              <th>工作台</th>
            </tr>
          </thead>
          <tbody>
            <tr *ngFor="let p of patients">
              <td>
                <span class="bed">{{ p.bed }}</span>
              </td>
              <td>
                <strong>{{ p.label }}</strong
                >
              </td>
              <td *ngFor="let code of ['HR', 'MAP', 'LACTATE']">
                <strong class="numeric">{{ p.vitals?.[code]?.value ?? '—' }}</strong
                ><small>{{
                  p.vitals?.[code] ? (p.vitals?.[code]?.eventTime | date: 'HH:mm') : (p.vitalsReadStatus === 'unavailable' ? '读取失败' : '缺失 / 过期')
                }}</small>
              </td>
              <td>
                <span
                  class="tag"
                  [class.danger]="p.latestAssessment?.screeningStatus === 'hemodynamic_instability'"
                  >{{
                    p.latestAssessment ? text(p.latestAssessment.screeningStatus) : '尚未筛查'
                  }}</span
                ><small *ngIf="p.latestAssessment">{{ p.latestAssessment.assessmentTime | date: 'MM-dd HH:mm' }} · {{ p.simulated ? '模拟' : '临床' }}</small
                ><small *ngIf="p.summaryLimitReached">摘要达到读取上限，需核查原始记录</small>
              </td>
              <td><a class="button" [routerLink]="['/patients', p.id]">打开</a></td>
            </tr>
          </tbody>
        </table>
        <div class="empty" *ngIf="patients.length === 0">未找到患者</div>
      </div>
      <div class="organ-hits" *ngIf="!search && icu08Hits.length"><h2>ARDS俯卧位筛查 俯卧位候选</h2><a *ngFor="let hit of icu08Hits" [routerLink]="['/patients', hit.id]"><b>{{hit.bed}} · {{hit.label}}</b><span>{{hit.severity}}<ng-container *ngIf="hit.pfAverage !== null"> · P/F24h {{hit.pfAverage}}</ng-container><ng-container *ngIf="hit.peep !== null"> · PEEP {{hit.peep}}</ng-container></span></a></div>
      <div class="organ-hits" *ngIf="!search && organHits.length"><h2>其他器官异常待复核</h2><a *ngFor="let hit of organHits" [routerLink]="['/patients', hit.id]"><b>{{hit.bed}} · {{hit.label}}</b><span>{{hit.organs}}</span></a></div>
      <footer class="pager" *ngIf="!error">
        <button (click)="page = page - 1; load()" [disabled]="page === 0 || busy">上一页</button
        ><span>第 {{ page + 1 }} 页</span
        ><button (click)="page = page + 1; load()" [disabled]="(page + 1) * 20 >= total || busy">
          下一页
        </button>
      </footer>
    </section>`,
  styles:[`.page-actions{display:flex;gap:8px;align-items:center}.batch-summary{display:flex;gap:6px;align-items:center;padding:9px 12px;margin:0 0 12px;background:#edf3f5;border-left:3px solid #397080;color:#24434d;font-size:13px;font-variant-numeric:tabular-nums}.organ-hits{margin-top:16px;border-top:1px solid #d8e0e2;padding-top:10px}.organ-hits h2{margin:0 0 8px;font-size:14px;font-weight:600;color:#263b42}.organ-hits a{display:grid;grid-template-columns:minmax(140px,220px) 1fr;gap:12px;padding:8px 10px;border-bottom:1px solid #e6ebec;color:#35474c;text-decoration:none}.organ-hits a:hover{background:#f5f8f8}.organ-hits a:focus-visible{outline:2px solid #397080;outline-offset:1px}.organ-hits a b{font-weight:600}.organ-hits a span{color:#6b777a}@media(max-width:600px){.organ-hits a{grid-template-columns:1fr;gap:3px}}`],
})
export class Patients implements OnInit {
  api = inject(Api);
  text = text;
  patients: Patient[] = [];
  total = 0;
  search = '';
  page = 0;
  busy = false;
  error = '';
  organChecked=0;scanTotal=0;organFailed=0;organNoTrigger=0;scanBusy=false;private scanGeneration=0;
  organHits:{id:string;bed:string;label:string;organs:string}[]=[];
  icu08Hits:{id:string;bed:string;label:string;severity:string;pfAverage:number|null;peep:number|null}[]=[];
  organUnknown=0;
  ngOnInit() {
    void this.load();
  }
  async load() {
    if(this.search||this.page!==0){this.scanGeneration++;this.scanBusy=false;}
    this.busy = true;
    this.error = '';
    try {
      const p = await this.api.get<Page<Patient>>(
        '/patients?search=' + encodeURIComponent(this.search) + '&page=' + this.page,
      );
      this.patients = p.items;
      this.total = p.total;
      if(!this.search && this.page===0) void this.scanAll();
    } catch (e) {
      this.error = errorMessage(e);
    } finally {
      this.busy = false;
    }
  }
  private async scanAll(){
    const generation=++this.scanGeneration;this.scanBusy=true;this.organChecked=0;this.scanTotal=0;this.organFailed=0;this.organUnknown=0;this.organNoTrigger=0;this.organHits=[];this.icu08Hits=[];
    try{
      const first=await this.api.get<Page<Patient>>('/patients?page=0&size=100');
      const all=first.items.slice();
      for(let i=1;i<Math.ceil(first.total/100);i++){const next=await this.api.get<Page<Patient>>('/patients?page='+i+'&size=100');all.push(...next.items);}
      if(generation!==this.scanGeneration)return;this.scanTotal=all.length;
      let cursor=0;
      const worker=async()=>{while(cursor<all.length&&generation===this.scanGeneration){const patient=all[cursor++];try{const data=await this.api.get<any>('/patients/'+encodeURIComponent(patient.id)+'/deterioration');if(generation!==this.scanGeneration)return;if(!data?.organs)this.organFailed++;else{const ards=data.specialty?.modules?.find((m:any)=>m.key==='ards');if(ards?.icu08Severity)this.icu08Hits.push({id:patient.id,bed:patient.bed,label:patient.label,severity:ards.icu08Severity,pfAverage:ards.icu08?.pfAverage??null,peep:ards.icu08?.peep??null});if(data.organs.some((o:any)=>o.status==='review_required'))this.organHits.push({id:patient.id,bed:patient.bed,label:patient.label,organs:data.organs.filter((o:any)=>o.status==='review_required').map((o:any)=>o.label).join('、')});else if(data.organs.some((o:any)=>o.status==='unknown'))this.organUnknown++;else if(data.organs.every((o:any)=>o.status==='no_observed_trigger'))this.organNoTrigger++;}}catch{if(generation!==this.scanGeneration)return;this.organFailed++;}this.organChecked++;}};
      await Promise.all(Array.from({length:Math.min(4,all.length)},worker));
    }catch{if(generation===this.scanGeneration)this.organFailed++;}
    finally{if(generation===this.scanGeneration)this.scanBusy=false;}
  }
}
