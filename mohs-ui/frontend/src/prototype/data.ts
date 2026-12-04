/** Fictional, fixed fixtures for the design prototype. These never represent production. */
export const DEMO_DATA_NOTICE = "Dados demonstrativos · nenhuma conexão com produção";

export type View = "overview" | "jobs" | "executions" | "capacity";
export type JobState = "active" | "paused";
export type ExecutionState = "succeeded" | "running" | "failed" | "queued";
export type ActivityWindow = "1h" | "6h" | "24h";

export interface Job {
  id: string;
  name: string;
  description: string;
  schedule: string;
  runner: string;
  state: JobState;
  lastRun: string;
  owner: string;
}

export interface Execution {
  id: string;
  jobId: string;
  jobName: string;
  state: ExecutionState;
  startedAt: string;
  duration: string;
  runner: string;
  attempt: number;
  error?: string;
}

export interface ActivityPoint {
  label: string;
  completed: number;
  failed: number;
}

export interface Runner {
  name: string;
  kind: "IO" | "CPU";
  running: number;
  capacity: number;
  description: string;
}

export const initialJobs: Job[] = [
  {
    id: "invoice-reconciliation",
    name: "Conciliar faturas",
    description: "Confere os pagamentos recebidos e atualiza o fechamento financeiro.",
    schedule: "A cada 15 minutos",
    runner: "io",
    state: "active",
    lastRun: "há 2 minutos",
    owner: "Financeiro",
  },
  {
    id: "catalog-sync",
    name: "Sincronizar catálogo",
    description: "Atualiza produtos, preços e disponibilidade nos canais de venda.",
    schedule: "A cada 5 minutos",
    runner: "io",
    state: "active",
    lastRun: "há 4 minutos",
    owner: "Comércio",
  },
  {
    id: "partner-poll",
    name: "Consultar parceiros",
    description: "Consulta os pedidos pendentes nas integrações de parceiros.",
    schedule: "A cada 10 minutos",
    runner: "partners",
    state: "active",
    lastRun: "há 6 minutos",
    owner: "Integrações",
  },
  {
    id: "search-reindex",
    name: "Atualizar índice de busca",
    description: "Reconstrói os documentos alterados no índice de produtos.",
    schedule: "A cada 30 minutos",
    runner: "cpu",
    state: "active",
    lastRun: "há 8 minutos",
    owner: "Plataforma",
  },
  {
    id: "mail-digest",
    name: "Enviar resumo diário",
    description: "Prepara o resumo de atividade para as equipes de operação.",
    schedule: "Dias úteis, às 08:30",
    runner: "io",
    state: "paused",
    lastRun: "ontem, às 08:30",
    owner: "Operações",
  },
  {
    id: "archive-ledger",
    name: "Arquivar lançamentos",
    description: "Consolida os lançamentos encerrados no arquivo de histórico.",
    schedule: "Todos os dias, à 01:00",
    runner: "io",
    state: "active",
    lastRun: "hoje, à 01:00",
    owner: "Financeiro",
  },
  {
    id: "metrics-rollup",
    name: "Consolidar métricas",
    description: "Agrega os eventos recentes para os relatórios operacionais.",
    schedule: "A cada 5 minutos",
    runner: "cpu",
    state: "active",
    lastRun: "há 1 minuto",
    owner: "Plataforma",
  },
  {
    id: "statement-export",
    name: "Exportar demonstrativos",
    description: "Gera os arquivos de demonstrativos solicitados pela equipe.",
    schedule: "Sob demanda",
    runner: "reports",
    state: "active",
    lastRun: "há 12 minutos",
    owner: "Financeiro",
  },
];

export const initialExecutions: Execution[] = [
  { id: "exec_a71f3c9e", jobId: "invoice-reconciliation", jobName: "Conciliar faturas", state: "running", startedAt: "14:32:08", duration: "12,4 s", runner: "io", attempt: 1 },
  { id: "exec_b82e4d0f", jobId: "metrics-rollup", jobName: "Consolidar métricas", state: "succeeded", startedAt: "14:31:40", duration: "842 ms", runner: "cpu", attempt: 1 },
  { id: "exec_c93d5e1a", jobId: "catalog-sync", jobName: "Sincronizar catálogo", state: "succeeded", startedAt: "14:30:12", duration: "2,8 s", runner: "io", attempt: 1 },
  {
    id: "exec_d04c6f2b",
    jobId: "partner-poll",
    jobName: "Consultar parceiros",
    state: "failed",
    startedAt: "14:28:04",
    duration: "30,0 s",
    runner: "partners",
    attempt: 3,
    error: "Tempo limite na consulta ao parceiro. Nenhuma resposta após 30 segundos. As três tentativas configuradas foram esgotadas.",
  },
  { id: "exec_e15b7a3c", jobId: "search-reindex", jobName: "Atualizar índice de busca", state: "succeeded", startedAt: "14:26:51", duration: "4,2 s", runner: "cpu", attempt: 1 },
  { id: "exec_f26a8b4d", jobId: "metrics-rollup", jobName: "Consolidar métricas", state: "succeeded", startedAt: "14:26:40", duration: "796 ms", runner: "cpu", attempt: 1 },
  { id: "exec_a37b9c5e", jobId: "catalog-sync", jobName: "Sincronizar catálogo", state: "succeeded", startedAt: "14:25:12", duration: "2,5 s", runner: "io", attempt: 1 },
  { id: "exec_b48c0d6f", jobId: "statement-export", jobName: "Exportar demonstrativos", state: "queued", startedAt: "14:24:56", duration: "—", runner: "reports", attempt: 0 },
  { id: "exec_c59d1e7a", jobId: "statement-export", jobName: "Exportar demonstrativos", state: "succeeded", startedAt: "14:22:18", duration: "8,6 s", runner: "reports", attempt: 1 },
  { id: "exec_d60e2f8b", jobId: "metrics-rollup", jobName: "Consolidar métricas", state: "succeeded", startedAt: "14:21:40", duration: "801 ms", runner: "cpu", attempt: 1 },
  { id: "exec_e71f3a9c", jobId: "catalog-sync", jobName: "Sincronizar catálogo", state: "succeeded", startedAt: "14:20:12", duration: "2,7 s", runner: "io", attempt: 1 },
  { id: "exec_f82a4b0d", jobId: "invoice-reconciliation", jobName: "Conciliar faturas", state: "succeeded", startedAt: "14:17:08", duration: "11,2 s", runner: "io", attempt: 1 },
];

const oneHourCompleted = [118, 136, 128, 152, 170, 162, 148, 176, 208, 194, 182, 216, 238, 222, 204, 232, 258, 246, 228, 264, 286, 272, 254, 278];
const sixHourCompleted = [594, 628, 571, 648, 692, 731, 684, 756, 813, 784, 846, 902, 871, 938, 986, 954, 1024, 1086, 1042, 1128, 1176, 1149, 1218, 1254];
const dayCompleted = [1824, 1742, 1638, 1512, 1396, 1248, 1084, 924, 812, 748, 693, 726, 842, 1138, 1684, 2268, 2942, 3418, 3826, 4174, 4386, 4618, 4872, 5024];

function chartPoints(values: number[], startMinutes: number, intervalMinutes: number, failures: Readonly<Record<number, number>>): ActivityPoint[] {
  return values.map((completed, index) => {
    const minuteOfDay = (startMinutes + index * intervalMinutes) % (24 * 60);
    const hours = Math.floor(minuteOfDay / 60).toString().padStart(2, "0");
    const minutes = Math.floor(minuteOfDay % 60).toString().padStart(2, "0");
    return { label: `${hours}:${minutes}`, completed, failed: failures[index] ?? 0 };
  });
}

/** Exactly 24 fixed observations in every window; labels and magnitudes change with the window. */
export const activityData: Record<ActivityWindow, ActivityPoint[]> = {
  "1h": chartPoints(oneHourCompleted, 13 * 60 + 35, 2.5, { 4: 1, 12: 2, 21: 1 }),
  "6h": chartPoints(sixHourCompleted, 8 * 60 + 45, 15, { 2: 2, 7: 1, 10: 3, 14: 1, 18: 2, 23: 1 }),
  "24h": chartPoints(dayCompleted, 15 * 60, 60, { 0: 2, 3: 1, 6: 1, 9: 2, 14: 1, 17: 3, 20: 1, 23: 4 }),
};

export const runnerData: Runner[] = [
  { name: "io", kind: "IO", running: 12, capacity: 64, description: "Integrações e tarefas de entrada e saída" },
  { name: "cpu", kind: "CPU", running: 4, capacity: 24, description: "Índices, cálculos e consolidação de métricas" },
  { name: "partners", kind: "IO", running: 2, capacity: 12, description: "Consultas aos serviços de parceiros" },
  { name: "reports", kind: "CPU", running: 0, capacity: 6, description: "Geração de arquivos e demonstrativos" },
];

function searchText(value: string): string {
  return value.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLocaleLowerCase("pt-BR");
}

/** Search accepts names, technical identifiers, runners and responsible teams. */
export function filterJobs(jobs: readonly Job[], query = "", state: JobState | "all" = "all"): Job[] {
  const needle = searchText(query.trim());
  return jobs.filter((job) =>
    (state === "all" || job.state === state) &&
    searchText(`${job.id} ${job.name} ${job.description} ${job.runner} ${job.owner}`).includes(needle),
  );
}

export function filterExecutions(executions: readonly Execution[], query = "", state: ExecutionState | "all" = "all"): Execution[] {
  const needle = searchText(query.trim());
  return executions.filter((execution) =>
    (state === "all" || execution.state === state) &&
    searchText(`${execution.id} ${execution.jobId} ${execution.jobName} ${execution.runner}`).includes(needle),
  );
}
