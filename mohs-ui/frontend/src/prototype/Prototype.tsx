import {lazy, type ReactNode, Suspense, useEffect, useRef, useState} from "react";
import {Dialog} from "radix-ui";
import {
    Activity,
    ArrowDown,
    ArrowLeft,
    ArrowRight,
    ArrowUpRight,
    Check,
    CheckCircle2,
    ChevronRight,
    CircleAlert,
    Clock3,
    Cpu,
    FlaskConical,
    Layers3,
    LayoutDashboard,
    ListChecks,
    Menu,
    Pause,
    Play,
    Plus,
    RotateCcw,
    Search,
    Server,
    SlidersHorizontal,
    Terminal,
    X,
} from "lucide-react";
import {
    activityData,
    type ActivityWindow,
    type Execution,
    type ExecutionState,
    filterExecutions,
    filterJobs,
    initialExecutions,
    initialJobs,
    type Job,
    runnerData,
    type View,
} from "./data";

const ActivityPlot = lazy(() => import("./ActivityPlot").then((module) => ({ default: module.ActivityPlot })));
const number = new Intl.NumberFormat("pt-BR");
const navigation = [
  { id: "overview", label: "Visão geral", icon: LayoutDashboard },
  { id: "jobs", label: "Jobs", icon: ListChecks },
  { id: "executions", label: "Execuções", icon: Activity },
  { id: "capacity", label: "Capacidade", icon: Server },
] as const;
const pageCopy: Record<View, { title: string; description: string }> = {
  overview: { title: "Visão geral", description: "O ritmo da operação, em um só lugar." },
  jobs: { title: "Jobs", description: "Agendamentos, responsáveis e próximas ações." },
  executions: { title: "Execuções", description: "Acompanhe cada execução, do início ao resultado." },
  capacity: { title: "Capacidade", description: "Ocupação e limites do nó que executa seus jobs." },
};
const statusCopy: Record<ExecutionState, string> = {
  succeeded: "Concluída", running: "Em execução", failed: "Falhou", queued: "Na fila",
};
type Selection = { type: "job"; id: string } | { type: "execution"; id: string };

function Status({ state }: { state: ExecutionState | "active" | "paused" }) {
  const label = state === "active" ? "Ativo" : state === "paused" ? "Pausado" : statusCopy[state];
  const Icon = state === "succeeded" ? CheckCircle2 : state === "failed" ? CircleAlert : state === "paused" ? Pause : state === "queued" ? Clock3 : Activity;
  return <span className={`mp-status mp-status-${state}`}><Icon size={12} aria-hidden="true" />{label}</span>;
}

function Modal({ title, description, children, onClose, drawer = false, label }: {
  title: string; description: string; children: ReactNode; onClose: () => void; drawer?: boolean; label?: string;
}) {
  const previousFocus = useRef(document.activeElement instanceof HTMLElement ? document.activeElement : null);
  return <Dialog.Root open onOpenChange={(open) => { if (!open) onClose(); }}>
    <Dialog.Portal>
      <Dialog.Overlay className="mp-overlay" />
      <Dialog.Content className={drawer ? "mp-dialog mp-inspector" : "mp-dialog mp-modal"}
        onCloseAutoFocus={(event) => {
          event.preventDefault();
          const target = previousFocus.current;
          if (target?.isConnected) target.focus();
          else document.querySelector<HTMLElement>(".mp-run-primary")?.focus();
        }}>
        <div className="mp-dialog-top"><span className="mp-eyebrow">{label ?? (drawer ? "Inspetor" : "Nova execução")}</span><Dialog.Close className="mp-icon-button" aria-label="Fechar"><X size={18} /></Dialog.Close></div>
        <div className="mp-dialog-heading"><Dialog.Title>{title}</Dialog.Title><Dialog.Description>{description}</Dialog.Description></div>
        {children}
      </Dialog.Content>
    </Dialog.Portal>
  </Dialog.Root>;
}

function CapacityBars({ compact = false }: { compact?: boolean }) {
  return <div className={compact ? "mp-capacity-bars compact" : "mp-capacity-bars"}>
    {runnerData.map((runner) => <div className="mp-runner" key={runner.name}>
      <div className="mp-runner-heading"><span className="mp-mono">{runner.name}</span><span>{runner.running}<span className="mp-muted"> / {runner.capacity}</span></span></div>
      <div className="mp-meter" role="meter" aria-label={`Ocupação do runner ${runner.name}`} aria-valuenow={runner.running} aria-valuemin={0} aria-valuemax={runner.capacity}>
        <span style={{ width: `${runner.running / runner.capacity * 100}%` }} />
      </div>
      {!compact && <p>{runner.description}</p>}
    </div>)}
  </div>;
}

function ExecutionTable({ rows, onSelect }: { rows: Execution[]; onSelect: (id: string) => void }) {
  return <div className="mp-table-scroll"><table className="mp-table"><caption className="mp-sr-only">Execuções demonstrativas de jobs</caption>
    <thead><tr><th scope="col">Job / execução</th><th scope="col">Status</th><th scope="col" className="mp-col-secondary">Início</th><th scope="col" className="mp-col-duration">Duração</th><th scope="col" className="mp-col-secondary">Runner</th><th scope="col"><span className="mp-sr-only">Detalhes</span></th></tr></thead>
    <tbody>{rows.map((row) => <tr key={row.id} className={row.state === "failed" ? "mp-row-failed" : undefined} onClick={() => onSelect(row.id)}>
      <td><button className="mp-job-link" onClick={(event) => { event.stopPropagation(); onSelect(row.id); }}><span>{row.jobName}</span><small>{row.id}</small></button></td>
      <td><Status state={row.state} /></td>
      <td className="mp-col-secondary mp-mono mp-muted">{row.startedAt}</td>
      <td className="mp-col-duration mp-mono">{row.duration}</td>
      <td className="mp-col-secondary"><span className="mp-runner-tag">{row.runner}</span></td>
      <td><button className="mp-icon-button" aria-label={`Detalhes de ${row.jobName}, ${row.id}`} onClick={(event) => { event.stopPropagation(); onSelect(row.id); }}><ArrowUpRight size={16} /></button></td>
    </tr>)}</tbody>
  </table></div>;
}

export function Prototype() {
  const [view, setView] = useState<View>("overview");
  const [range, setRange] = useState<ActivityWindow>("24h");
  const [jobs, setJobs] = useState(initialJobs);
  const [executions, setExecutions] = useState(initialExecutions);
  const [selection, setSelection] = useState<Selection | null>(null);
  const [runJob, setRunJob] = useState<string | null>(null);
  const [searchOpen, setSearchOpen] = useState(false);
  const [search, setSearch] = useState("");
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState<ExecutionState | "all">("all");
  const [jobStatus, setJobStatus] = useState<"all" | "active" | "paused">("all");
  const [navOpen, setNavOpen] = useState(false);
  const [toast, setToast] = useState("");
  const [limit, setLimit] = useState(8);
  const [oldestFirst, setOldestFirst] = useState(false);
  const serial = useRef(0);
  const mobileMenuTrigger = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!toast) return;
    const timer = window.setTimeout(() => setToast(""), 5000);
    return () => window.clearTimeout(timer);
  }, [toast]);
  useEffect(() => {
    const handle = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        if (document.querySelector('[role="dialog"]')) return;
        event.preventDefault(); setSearchOpen(true);
      }
    };
    document.addEventListener("keydown", handle);
    return () => document.removeEventListener("keydown", handle);
  }, []);

  function navigate(next: View) {
    setView(next); setQuery(""); setStatus("all"); setJobStatus("all"); setLimit(8); setOldestFirst(false); setNavOpen(false);
    window.scrollTo({ top: 0, behavior: "instant" });
  }
  function toggleJob(job: Job) {
    setJobs((current) => current.map((item) => item.id === job.id ? { ...item, state: item.state === "active" ? "paused" : "active" } : item));
    setToast(`${job.state === "active" ? "Agendamento pausado" : "Agendamento retomado"} na demonstração.`);
  }
  function simulateRun(id: string) {
    const job = jobs.find((item) => item.id === id);
    if (!job) return;
    serial.current += 1;
    const execution: Execution = { id: `demo-manual-${String(serial.current).padStart(3, "0")}`, jobId: job.id, jobName: job.name, state: "queued", startedAt: "agora", duration: "—", runner: job.runner, attempt: 1 };
    setExecutions((current) => [execution, ...current]);
    setRunJob(null); setSelection({ type: "execution", id: execution.id });
    setToast("Execução adicionada à fila de demonstração.");
  }
  function retry(execution: Execution) {
    setExecutions((current) => {
      const item = current.find((candidate) => candidate.id === execution.id);
      if (!item) return current;
      const retried: Execution = { ...item, state: "queued", duration: "—", attempt: item.attempt + 1, startedAt: "agora", error: undefined };
      return [retried, ...current.filter((candidate) => candidate.id !== item.id)];
    });
    setToast("Nova tentativa adicionada à fila de demonstração.");
  }
  const selectedJob = selection?.type === "job" ? jobs.find((item) => item.id === selection.id) : undefined;
  const selectedExecution = selection?.type === "execution" ? executions.find((item) => item.id === selection.id) : undefined;
  const rangeData = activityData[range];
  const completed = rangeData.reduce((total, item) => total + item.completed, 0);
  const failed = rangeData.reduce((total, item) => total + item.failed, 0);
  const running = runnerData.reduce((total, item) => total + item.running, 0);
  const totalCapacity = runnerData.reduce((total, item) => total + item.capacity, 0);
  const failedExecutions = executions.filter((item) => item.state === "failed");
  const pausedJobs = jobs.filter((item) => item.state === "paused");
  const filteredExecutions = filterExecutions(executions, query, status);
  const sortedExecutions = view === "executions" && oldestFirst ? [...filteredExecutions].reverse() : filteredExecutions;
  const filteredJobs = filterJobs(jobs, query, jobStatus);

  function sidebarContent() {
    return <>
      <div className="mp-brand"><div className="mp-brand-mark" aria-hidden="true"><span /><span /><span /></div><span>mohs<span className="mp-brand-period">.</span></span></div>
      <div className="mp-workspace"><span className="mp-workspace-icon"><Layers3 size={17} /></span><div><strong>Workspace</strong><small>Scheduler & orchestration</small></div></div>
      <div className="mp-nav-label">OPERAÇÃO</div>
      <nav aria-label="Navegação principal" className="mp-nav">{navigation.map((item) => <button key={item.id} aria-current={view === item.id ? "page" : undefined} onClick={() => navigate(item.id)}><item.icon size={18} /><span>{item.label}</span>{item.id === "jobs" && <small>{jobs.length}</small>}</button>)}</nav>
      <div className="mp-sidebar-bottom"><div className="mp-sandbox"><FlaskConical size={15} /><div><strong>Sandbox de design</strong><small>Dados demonstrativos</small></div></div><a href="/mohs-ui/"><ArrowLeft size={15} />Voltar ao painel atual</a><div className="mp-sidebar-version"><span>MOHS / CONCEITO 01</span><span>2026</span></div></div>
    </>;
  }
  function executionFilters() {
    return <div className="mp-table-tools"><div className="mp-tabs" role="group" aria-label="Filtrar execuções por estado">
      {([['all', 'Todas'], ['failed', 'Falhas'], ['running', 'Em execução']] as const).map(([key, label]) => <button key={key} aria-pressed={status === key} className={status === key ? "selected" : ""} onClick={() => { setStatus(key); setLimit(8); }}>{label}{key === 'failed' && <small>{failedExecutions.length}</small>}</button>)}
      </div><label className="mp-search-field"><Search size={15} /><span className="mp-sr-only">Buscar execuções</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Buscar execução..." /></label></div>;
  }
  function emptyResults() {
    return <div className="mp-empty"><Search size={26} /><h3>Nenhum resultado encontrado</h3><p>Tente outro nome ou remova os filtros.</p><button className="mp-button" onClick={() => { setQuery(""); setStatus("all"); setJobStatus("all"); }}>Limpar filtros</button></div>;
  }

  return <div className="mp-app">
    <a className="mp-skip" href="#prototype-workspace">Ir para o conteúdo</a>
    <aside className="mp-sidebar">{sidebarContent()}</aside>
    <div className="mp-work-area">
      <header className="mp-topbar"><button ref={mobileMenuTrigger} className="mp-icon-button mp-mobile-menu" onClick={() => setNavOpen(true)} aria-label="Abrir navegação" aria-expanded={navOpen} aria-controls="prototype-mobile-nav"><Menu size={20} /></button><div className="mp-breadcrumb"><span>Workspace</span><ChevronRight size={13} /><strong>{pageCopy[view].title}</strong></div><div className="mp-topbar-end"><span className="mp-prototype-label"><FlaskConical size={13} />Protótipo</span><span className="mp-demo-label">Dados demonstrativos</span><button className="mp-global-search" onClick={() => setSearchOpen(true)} aria-label="Buscar páginas e jobs"><Search size={16} /><span>Buscar</span><kbd>Ctrl K</kbd></button></div></header>
      <main id="prototype-workspace" className="mp-main" tabIndex={-1}>
        <div className="mp-page-heading"><div><div className="mp-eyebrow">MOHS WORKSPACE</div><h1>{pageCopy[view].title}</h1><p>{pageCopy[view].description}</p></div><div className="mp-page-actions">{view === "overview" && <div className="mp-period" role="group" aria-label="Período da atividade">{(['1h', '6h', '24h'] as const).map((item) => <button key={item} aria-pressed={range === item} className={range === item ? "selected" : ""} onClick={() => setRange(item)}>{item}</button>)}</div>}<button className="mp-button mp-button-primary mp-run-primary" onClick={() => setRunJob(jobs[0]?.id ?? "")}><Plus size={17} />Executar job</button></div></div>

        {view === "overview" && <>
          <div className="mp-metrics">
            <div className="mp-metric"><span>Execuções no período</span><strong>{number.format(completed + failed)}<Activity size={21} /></strong><small>Últimas {range === '1h' ? '1 hora' : range === '6h' ? '6 horas' : '24 horas'}</small></div>
            <div className="mp-metric"><span>Taxa de sucesso</span><strong>{((completed / (completed + failed)) * 100).toLocaleString('pt-BR', { maximumFractionDigits: 2, minimumFractionDigits: 2 })}<em>%</em></strong><small className="mp-good"><CheckCircle2 size={12} />{number.format(completed)} concluídas</small></div>
            <div className="mp-metric"><span>Jobs ativos</span><strong>{jobs.filter((job) => job.state === 'active').length}<em>/ {jobs.length}</em></strong><small>{pausedJobs.length} agendamento{pausedJobs.length === 1 ? '' : 's'} pausado{pausedJobs.length === 1 ? '' : 's'}</small></div>
            <div className="mp-metric"><span>Ocupação do nó</span><strong>{running}<em>/ {totalCapacity}</em></strong><small>{runnerData.length} runners · demo-worker-01</small></div>
          </div>
          <section className="mp-activity-layout" aria-label="Atividade e atenção">
            <div className="mp-activity-main"><div className="mp-section-heading"><div><h2>Atividade de execuções</h2><p>Volume de trabalho ao longo do período.</p></div><span className="mp-small-tag">CLUSTER</span></div><Suspense fallback={<div className="mp-chart-loading" role="status">Carregando atividade…</div>}><ActivityPlot range={range} /></Suspense></div>
            <aside className="mp-context"><div className="mp-section-heading"><h2>Precisa de atenção</h2><span className="mp-count">{failedExecutions.length + pausedJobs.length}</span></div>
              <div className="mp-attention-list">{failedExecutions.map((execution) => <button key={execution.id} className="mp-attention-item" onClick={() => setSelection({ type: 'execution', id: execution.id })}><span className="mp-attention-icon danger"><CircleAlert size={17} /></span><span><strong>{execution.jobName}</strong><small>Falha na última tentativa</small></span><ChevronRight size={15} /></button>)}{pausedJobs.map((job) => <button key={job.id} className="mp-attention-item" onClick={() => setSelection({ type: 'job', id: job.id })}><span className="mp-attention-icon warning"><Pause size={16} /></span><span><strong>{job.name}</strong><small>Agendamento pausado</small></span><ChevronRight size={15} /></button>)}{failedExecutions.length + pausedJobs.length === 0 && <div className="mp-all-clear"><CheckCircle2 size={18} /><span>Nenhum item precisa de atenção.</span></div>}</div>
              <div className="mp-context-capacity"><div className="mp-section-heading"><h3>Capacidade do nó</h3><button className="mp-text-button" onClick={() => navigate('capacity')} aria-label="Ver capacidade do nó"><ArrowUpRight size={16} /></button></div><CapacityBars compact /></div>
            </aside>
          </section>
          <section className="mp-list-section"><div className="mp-section-heading"><div className="mp-heading-inline"><h2>Últimas execuções</h2><span className="mp-count">{executions.length}</span></div><button className="mp-text-button" onClick={() => navigate('executions')}>Ver todas<ArrowRight size={14} /></button></div>{executionFilters()}{sortedExecutions.length ? <ExecutionTable rows={sortedExecutions.slice(0, 5)} onSelect={(id) => setSelection({ type: 'execution', id })} /> : emptyResults()}<div className="mp-table-foot"><span>Exibindo {Math.min(sortedExecutions.length, 5)} de {sortedExecutions.length} execuções demonstrativas</span><span><span className="mp-snapshot-dot" />Snapshot local</span></div></section>
        </>}

        {view === "executions" && <section className="mp-list-section mp-standalone-list"><div className="mp-section-heading"><div className="mp-heading-inline"><h2>Histórico de execuções</h2><span className="mp-count">{executions.length}</span></div><button className="mp-button mp-button-small" onClick={() => setOldestFirst(!oldestFirst)}><ArrowDown size={14} className={oldestFirst ? 'mp-rotate' : ''} />{oldestFirst ? 'Mais antigas' : 'Mais recentes'}</button></div>{executionFilters()}{sortedExecutions.length ? <ExecutionTable rows={sortedExecutions.slice(0, limit)} onSelect={(id) => setSelection({ type: 'execution', id })} /> : emptyResults()}<div className="mp-table-foot"><span>{Math.min(limit, sortedExecutions.length)} de {sortedExecutions.length} execuções</span>{limit < sortedExecutions.length && <button className="mp-text-button" onClick={() => setLimit(limit + 8)}>Carregar mais<ArrowDown size={14} /></button>}</div></section>}

        {view === "jobs" && <section className="mp-list-section mp-standalone-list"><div className="mp-table-tools"><label className="mp-search-field mp-search-wide"><Search size={16} /><span className="mp-sr-only">Buscar jobs</span><input value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Buscar por nome ou responsável..." /></label><label className="mp-select-label"><SlidersHorizontal size={15} /><span className="mp-sr-only">Estado do job</span><select value={jobStatus} onChange={(event) => setJobStatus(event.target.value as typeof jobStatus)}><option value="all">Todos os estados</option><option value="active">Ativos</option><option value="paused">Pausados</option></select></label></div>
          {filteredJobs.length ? <div className="mp-table-scroll"><table className="mp-table mp-jobs-table"><caption className="mp-sr-only">Jobs demonstrativos</caption><thead><tr><th scope="col">Job</th><th scope="col">Estado</th><th scope="col" className="mp-col-secondary">Agendamento</th><th scope="col" className="mp-col-secondary">Última execução</th><th scope="col">Ações</th></tr></thead><tbody>{filteredJobs.map((job) => <tr key={job.id}><td><button className="mp-job-link" onClick={() => setSelection({ type: 'job', id: job.id })}><span>{job.name}</span><small>{job.id}</small></button></td><td><Status state={job.state} /></td><td className="mp-col-secondary mp-muted">{job.schedule}</td><td className="mp-col-secondary mp-muted">{job.lastRun}</td><td><div className="mp-row-actions"><button className="mp-icon-button" onClick={() => setRunJob(job.id)} aria-label={`Executar ${job.name}`} title="Executar job"><Play size={15} /></button><button className="mp-icon-button" onClick={() => toggleJob(job)} aria-label={`${job.state === 'active' ? 'Pausar' : 'Retomar'} agendamento de ${job.name}`} title={job.state === 'active' ? 'Pausar agendamento' : 'Retomar agendamento'}>{job.state === 'active' ? <Pause size={15} /> : <RotateCcw size={15} />}</button></div></td></tr>)}</tbody></table></div> : emptyResults()}<div className="mp-table-foot"><span>{filteredJobs.length} de {jobs.length} jobs</span><span>As ações são simuladas</span></div>
        </section>}

        {view === "capacity" && <>
          <div className="mp-node-banner"><span className="mp-node-icon"><Server size={24} /></span><div><h2>demo-worker-01</h2><p>Leituras deste nó · ambiente demonstrativo</p></div><span className="mp-status mp-status-active"><CheckCircle2 size={13} />Disponível</span></div>
          <div className="mp-capacity-summary"><div><span>Slots ocupados</span><strong>{running}<small> / {totalCapacity}</small></strong></div><div><span>Utilização</span><strong>{Math.round(running / totalCapacity * 100)}<small>%</small></strong></div><div><span>Runners</span><strong>{runnerData.length}</strong></div></div>
          <div className="mp-capacity-layout"><section><div className="mp-section-heading"><div><h2>Distribuição de trabalho</h2><p>Ocupação atual em relação à capacidade configurada.</p></div><Cpu size={18} className="mp-muted" /></div><CapacityBars /></section><aside className="mp-policies"><div className="mp-section-heading"><h2>Limites de throughput</h2></div><div><span className="mp-mono">partner-api</span><strong>100 <small>execuções / minuto</small></strong><p>Compartilhado entre todos os nós do cluster.</p></div><div><span className="mp-mono">mail-delivery</span><strong>600 <small>execuções / minuto</small></strong><p>Evita picos no envio de mensagens.</p></div><p className="mp-policy-note"><Clock3 size={15} />Valores de exemplo para este conceito.</p></aside></div>
        </>}
        <footer className="mp-footer"><span>Mohs <span className="mp-footer-separator">/</span> Feito para manter a operação visível.</span><button onClick={() => { setJobs(initialJobs); setExecutions(initialExecutions); setQuery(''); setStatus('all'); setJobStatus('all'); setToast('Cenário demonstrativo restaurado.'); }}><RotateCcw size={12} />Restaurar demonstração</button></footer>
      </main>
    </div>

    {navOpen && <Dialog.Root open onOpenChange={setNavOpen}><Dialog.Portal><Dialog.Overlay className="mp-overlay" /><Dialog.Content id="prototype-mobile-nav" className="mp-mobile-sidebar" onCloseAutoFocus={(event) => { event.preventDefault(); mobileMenuTrigger.current?.focus(); }}><Dialog.Title className="mp-sr-only">Navegação</Dialog.Title><Dialog.Description className="mp-sr-only">Navegue pelas telas do protótipo.</Dialog.Description><Dialog.Close className="mp-icon-button mp-mobile-close" aria-label="Fechar navegação"><X size={18} /></Dialog.Close>{sidebarContent()}</Dialog.Content></Dialog.Portal></Dialog.Root>}

    {selectedExecution && <Modal drawer title={selectedExecution.jobName} description="Detalhes de uma execução demonstrativa." onClose={() => setSelection(null)} label="DETALHES DA EXECUÇÃO">
      <div className="mp-inspector-body"><div className="mp-inspector-status"><Status state={selectedExecution.state} /><span className="mp-mono">{selectedExecution.id}</span></div>
      {selectedExecution.error && <div className="mp-error-box"><CircleAlert size={18} /><div><strong>A execução precisa de atenção</strong><p>Consulte o erro antes de iniciar uma nova tentativa.</p></div></div>}
      <section className="mp-detail-section"><h3>Contexto</h3><dl className="mp-detail-grid"><dt>Job</dt><dd className="mp-mono">{selectedExecution.jobId}</dd><dt>Runner</dt><dd className="mp-mono">{selectedExecution.runner}</dd><dt>Início</dt><dd>{selectedExecution.startedAt}</dd><dt>Duração</dt><dd>{selectedExecution.duration}</dd><dt>Tentativa</dt><dd>{selectedExecution.attempt}</dd></dl></section>
      <section className="mp-detail-section"><h3>Linha do tempo</h3><ol className="mp-timeline"><li><span><Check size={12} /></span><div><strong>Execução agendada</strong><small>Recebida pelo scheduler</small></div></li><li className={selectedExecution.state === 'queued' ? 'pending' : ''}><span>{selectedExecution.state === 'queued' ? <Clock3 size={12} /> : <Check size={12} />}</span><div><strong>{selectedExecution.state === 'queued' ? 'Aguardando runner' : 'Processamento iniciado'}</strong><small>{selectedExecution.runner}</small></div></li>{selectedExecution.state !== 'queued' && <li className={selectedExecution.state === 'failed' ? 'failed' : selectedExecution.state === 'running' ? 'pending' : ''}><span>{selectedExecution.state === 'failed' ? <X size={12} /> : selectedExecution.state === 'running' ? <Activity size={12} /> : <Check size={12} />}</span><div><strong>{statusCopy[selectedExecution.state]}</strong><small>{selectedExecution.duration}</small></div></li>}</ol></section>
      {selectedExecution.error && <section className="mp-detail-section"><h3><Terminal size={14} />Erro registrado</h3><pre className="mp-error-code">{selectedExecution.error}</pre></section>}
      <p className="mp-detail-note">Este cenário usa dados fictícios. Nenhuma ação altera o ambiente real.</p></div>
      <div className="mp-inspector-footer"><button className="mp-button" onClick={() => setSelection(null)}>Fechar detalhes</button>{selectedExecution.state === 'failed' && <button className="mp-button mp-button-primary" onClick={() => retry(selectedExecution)}><RotateCcw size={15} />Tentar novamente</button>}</div>
    </Modal>}

    {selectedJob && <Modal drawer title={selectedJob.name} description={selectedJob.description} onClose={() => setSelection(null)} label="CONFIGURAÇÃO DO JOB"><div className="mp-inspector-body"><div className="mp-inspector-status"><Status state={selectedJob.state} /><span className="mp-mono">{selectedJob.owner}</span></div><section className="mp-detail-section"><h3>Agendamento</h3><div className="mp-schedule-detail"><Clock3 size={21} /><div><strong>{selectedJob.schedule}</strong><p>{selectedJob.state === 'paused' ? 'Disparo automático pausado. Execuções manuais continuam disponíveis.' : 'Disparo automático habilitado.'}</p></div></div></section><section className="mp-detail-section"><h3>Configuração</h3><dl className="mp-detail-grid"><dt>Identificador</dt><dd className="mp-mono">{selectedJob.id}</dd><dt>Responsável</dt><dd>{selectedJob.owner}</dd><dt>Runner</dt><dd className="mp-mono">{selectedJob.runner}</dd><dt>Última execução</dt><dd>{selectedJob.lastRun}</dd></dl></section><section className="mp-detail-section"><h3>Execuções recentes</h3><div className="mp-related-list">{executions.filter((item) => item.jobId === selectedJob.id).map((item) => <button key={item.id} onClick={() => setSelection({ type: 'execution', id: item.id })}><span className="mp-mono">{item.startedAt}</span><Status state={item.state} /><ChevronRight size={14} /></button>)}</div></section><p className="mp-detail-note">Configuração demonstrativa. Alterações ficam somente nesta sessão.</p></div><div className="mp-inspector-footer"><button className="mp-button" onClick={() => toggleJob(selectedJob)}>{selectedJob.state === 'active' ? <Pause size={14} /> : <Play size={14} />}{selectedJob.state === 'active' ? 'Pausar agenda' : 'Retomar agenda'}</button><button className="mp-button mp-button-primary" onClick={() => { setRunJob(selectedJob.id); setSelection(null); }}><Play size={14} />Executar job</button></div></Modal>}

    {runJob !== null && <Modal title="Executar um job" description="Escolha um job para adicionar à fila de demonstração." onClose={() => setRunJob(null)}><form onSubmit={(event) => { event.preventDefault(); simulateRun(runJob); }} className="mp-run-form"><label htmlFor="demo-job">Job</label><select id="demo-job" value={runJob} onChange={(event) => setRunJob(event.target.value)}>{jobs.map((job) => <option key={job.id} value={job.id}>{job.name}</option>)}</select><div className="mp-demo-notice"><FlaskConical size={18} /><p>Esta ação é uma simulação. Nenhum job será executado no ambiente real.</p></div><div className="mp-modal-actions"><button type="button" className="mp-button" onClick={() => setRunJob(null)}>Cancelar</button><button type="submit" className="mp-button mp-button-primary"><Play size={15} />Simular execução</button></div></form></Modal>}

    {searchOpen && <Modal title="Buscar no workspace" description="Encontre uma página ou um job pelo nome." label="BUSCA RÁPIDA" onClose={() => { setSearchOpen(false); setSearch(''); }}><div className="mp-command-search"><Search size={18} /><input autoFocus aria-label="Buscar páginas e jobs" placeholder="Digite para buscar..." value={search} onChange={(event) => setSearch(event.target.value)} /></div><div className="mp-command-results">{navigation.filter((item) => item.label.toLocaleLowerCase('pt-BR').includes(search.toLocaleLowerCase('pt-BR'))).map((item) => <button key={item.id} onClick={() => { navigate(item.id); setSearchOpen(false); setSearch(''); }}><item.icon size={18} /><span>{item.label}</span><ArrowRight size={14} /></button>)}{filterJobs(jobs, search).map((job) => <button key={job.id} onClick={() => { setSearchOpen(false); setSearch(''); setSelection({ type: 'job', id: job.id }); }}><ListChecks size={17} /><span>{job.name}<small>{job.id}</small></span><ArrowUpRight size={14} /></button>)}</div></Modal>}
    <div className={`mp-toast ${toast ? 'visible' : ''}`} role="status" aria-live="polite">{toast && <><CheckCircle2 size={17} /><span>{toast}</span><button aria-label="Fechar aviso" onClick={() => setToast('')}><X size={15} /></button></>}</div>
  </div>;
}
