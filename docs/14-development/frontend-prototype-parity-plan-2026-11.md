# Plano de paridade integral com o protótipo

Implementação iniciada em 16/11/2026. As quatro telas operam no JAR distribuível. Em 04/12/2026, o gráfico da Visão geral ficou a menos de 1 px da referência em 320 e 390 px. O LCP ficou entre 2.208 e 2.452 ms nas 18 aberturas frias dessas larguras. O aceite integral segue aberto pela paridade visual e pela atribuição dos alertas relativos de latência do backend. A referência de 15/11/2026 está congelada por hashes e capturas. [Validação integrada](../reviews/frontend-parity/e3-e6-overview-capacity/README.md) · [Visão geral no JAR](../reviews/frontend-parity/overview-chart-alignment/README.md) · [Análise dos 19 alertas](../reviews/performance/polling-peaks/README.md).

O [incremento de referência e estrutura compartilhada](../reviews/frontend-parity/e0-e2-shell/README.md) iniciou E0/E2: testes de navegador, capturas do protótipo, geometria do shell, português compartilhado, inspetores e feedback. E0/E2 permanecem parciais; contratos, telas e critérios completos de performance/integração continuam pendentes conforme a matriz. As verificações e limitações estão registradas no relatório, sem alterar a definição de pronto abaixo.

O [segundo incremento — Jobs e execução global](../reviews/frontend-parity/e2-e4-jobs/README.md) avança E2/E4 com filtros internos, tabela responsiva, ações por linha, histórico relacionado e modal compartilhado. Usa os contratos existentes; metadados e última execução agregada continuam em E1a. A conclusão integral e os critérios abaixo permanecem pendentes.

E1a avançou com [metadados de negócio](../reviews/frontend-parity/e1a-job-metadata/README.md) e [início de tentativa e última execução](../reviews/frontend-parity/e1a-attempt-start/README.md). Jobs agora recebe descrição, responsável e última admissão persistida, inclusive retries de uma execução antiga. O início admitido é distinto da aquisição e da última tentativa concluída. Os relatórios registram testes, expansão nos quatro bancos e medições; o read model completo de execuções, runner histórico, filtros/cursor, linha do tempo e os critérios globais ainda estão pendentes.

A implementação das quatro telas inclui [Visão geral e Capacidade](../reviews/frontend-parity/e3-e6-overview-capacity/README.md). O relatório relaciona as áreas do produto aos testes. A [carga concorrente](../reviews/performance/capacity-history-mixed/README.md) comparou os pacotes em quatro bancos. A [restauração](../reviews/frontend-parity/e3-e6-overview-capacity/recovery.md) conferiu a preservação das oito tabelas originais.

## Objetivo e definição de pronto

Implementar na aplicação real toda a experiência do protótipo Concept 01: as quatro telas, composição, tipografia, dimensões, textos em português, tabelas, gráfico, inspetores, modais, busca, feedback e interações. O protótipo passa a ser a especificação visual e funcional da entrega.

A conclusão exige que todos os itens da matriz abaixo estejam implementados, conectados a dados reais quando operacionais e validados. Uma mudança apenas de cores, fontes ou espaçamentos não encerra este plano. Recursos que dependem de dados ainda ausentes incluem trabalho de API, engine e persistência.

Toda alteração de backend exige um ciclo de análise de performance e tuning da JVM, com comparação antes/depois e conclusão registrada. Toda alteração de banco de dados ou de acesso à persistência exige também análise dos planos de execução e do desempenho em **H2, PostgreSQL, MySQL e SQL Server**, separadamente. Esses critérios são obrigatórios por alteração e fazem parte da definição de pronto, além da paridade visual e funcional.

A entrega também exige regressão visual automatizada, performance do navegador, validação do pacote distribuído, ensaio de migração/recuperação quando houver mudança de dados, testes de falhas nos fluxos reais e correlação operacional. Os critérios G-VISUAL, G-WEB, G-PACOTE, G-MIGRACAO, G-FLUXOS e G-OBS abaixo complementam os 33 itens de paridade; todos começam pendentes de implementação e evidência.

Referências principais:

- [Telas e interações do protótipo](../../mohs-ui/frontend/src/prototype/Prototype.tsx).
- [Geometria, estados visuais e breakpoints](../../mohs-ui/frontend/src/prototype/prototype.css).
- [Gráfico de referência](../../mohs-ui/frontend/src/prototype/ActivityPlot.tsx).
- [Modelo de dados demonstrativo](../../mohs-ui/frontend/src/prototype/data.ts).
- [Contratos atuais do frontend](../../mohs-ui/frontend/src/types/api.ts).

As comparações desta etapa foram feitas no código. A implementação deverá produzir comparação visual lado a lado com os mesmos dados, dimensões e estados. As verificações anteriores estão documentadas em [direção visual](frontend-light-design-2026-11.md) e [melhorias de uso](frontend-operational-ux-2026-11.md).

## Decisões de escopo

- Navegação principal com **Visão geral, Jobs, Execuções e Capacidade**, como no protótipo.
- **Português brasileiro em toda a interface**, inclusive acessibilidade, erros e confirmações. IDs, expressões cron e valores enviados à API mantêm seu formato de contrato. O idioma não altera o fuso do usuário.
- Layout principal e comportamento responsivo reproduzidos da referência. Isso inclui a tabela móvel com colunas secundárias ocultadas do protótipo, substituindo a lista móvel atual na apresentação padrão. As informações omitidas no celular continuam acessíveis no inspetor.
- Recursos operacionais existentes além do protótipo continuam disponíveis por filtros, configurações ou detalhes avançados, sem ocupar a composição principal: payload JSON, reagendamento, cancelamento, estados adicionais, diagnósticos, colunas opcionais e visualizações salvas.
- Dados e nomes operacionais vêm do ambiente real. A rota demonstrativa mantém todos os elementos próprios da demonstração: avisos, sandbox, simulações, link de retorno e restauração do cenário. A aplicação operacional conserva os espaços de contexto e feedback, com informações verdadeiras de conexão e ambiente. A restauração da demonstração atua exclusivamente sobre as fixtures da demonstração.
- O protótipo atual não contém exportação de dados, cadastro de jobs, seletor de idioma nem central persistente de notificações. “Exportar demonstrativos” é um nome de job de exemplo. Esses recursos não são necessários para reproduzir a referência.

## Base existente a reaproveitar

Já existem Geist e JetBrains Mono locais, fundo claro, superfícies brancas, azul `#2457d6`, grafite `#202936`, sidebar de 216 px e conteúdo com largura máxima de 1560 px. Também existem componentes Radix, Recharts, carregamento por rota, busca por teclado, consultas TanStack Query, SSE e APIs de executar, pausar, retomar e repetir.

Devem acompanhar a migração: filtros e detalhes na URL, Voltar/Avançar, `UI_BASE` e `API_BASE` configuráveis, CSRF, idempotência da execução manual, validação de payload, tratamento de conflitos, preservação de rascunho, foco de teclado, preferências, datas com fuso e atualização explícita dos dados.

## Matriz obrigatória de paridade

Todos os itens começam pendentes de validação contra a referência; alguns já têm infraestrutura parcial.

| ID | Elemento do protótipo | Entrega necessária |
| --- | --- | --- |
| P01 | Marca e sidebar | Altura da marca, bloco de workspace com ícone e divisórias, rótulo OPERAÇÃO, marcador lateral ativo, contador real de jobs e rodapé equivalentes. |
| P02 | Navegação com quatro destinos | Criar Capacidade unificada; compatibilizar `/runners` e `/rate-limits` com os destinos/seções correspondentes. |
| P03 | Barra superior | Breadcrumb, busca compacta, indicação Ctrl/Cmd+K e alinhamentos; acomodar estado real de conexão e atualização no contexto operacional. |
| P04 | Cabeçalho de página | Título, descrição e ações na mesma posição e proporção; seletor 1h/6h/24h na Visão geral; Executar job em todas as telas. |
| P05 | Sistema visual | Geometria de botões, ícones, campos, divisórias, bordas, badges, espaçamentos, hover, foco, transições e estados desabilitados. |
| P06 | Idioma | Todos os textos, números, datas relativas, calendário, tooltips e nomes acessíveis em pt-BR. |
| P07 | Quatro indicadores da Visão geral | Execuções no período; taxa de sucesso com concluídas; jobs ativos/total com pausados; ocupação do nó com runners e identidade. |
| P08 | Gráfico histórico | Área azul de concluídas por intervalo, escala de contagem, legendas, total de falhas, tooltip com ambas as séries e períodos 1h/6h/24h. |
| P09 | Coluna de atenção | Ícone, nome amigável, motivo, seta, contador e estado sem pendências; abrir o inspetor do item correto. Consulta limitada, com total e acesso ao restante quando houver muitos itens. |
| P10 | Capacidade compacta | Barras reais por runner abaixo da atenção e acesso à tela Capacidade. |
| P11 | Últimas execuções na Visão geral | Cinco linhas, filtros Todas/Falhas/Em execução, busca, contador, Ver todas e rodapé com quantidade e atualização. |
| P12 | Lista de Jobs | Nome principal, ID secundário, Estado, Agendamento, Última execução e Ações, na ordem da referência. |
| P13 | Filtros de Jobs | Busca dentro do painel e seletor de estado; busca sem distinção de caixa/acentos em nome, ID, descrição, runner e responsável. |
| P14 | Ações de Jobs nas linhas | Executar, pausar e retomar no local previsto; loading e erro por operação, evitando abertura acidental do inspetor. |
| P15 | Lista de Execuções | Job/execução na mesma célula; Status, Início, Duração, Runner e abertura dos detalhes. Destaque de falha e ícones nos badges. |
| P16 | Filtros de Execuções | Tabs de estado com sublinhado, contador de falhas e busca textual global por execução, job e runner. |
| P17 | Ordenação | Mais recentes/Mais antigas sobre todo o conjunto filtrado, com cursor compatível com a ordenação. |
| P18 | Carregar mais e contagens | Oito registros iniciais e lotes de oito, como na referência; acumular sem duplicações e exibir quantidade carregada/total verdadeiro. |
| P19 | Estados vazios | Nenhum resultado, explicação e Limpar filtros; também tratar ausência de dados e erro de consulta de forma distinta. |
| P20 | Estrutura dos inspetores | Largura desktop de 466 px, identificação superior, nome como título, descrição, corpo rolável e rodapé fixo de ações. |
| P21 | Inspetor de Job | Estado, responsável, destaque do agendamento, configuração resumida, última execução e execuções recentes clicáveis. |
| P22 | Ações do inspetor de Job | Pausar/retomar e Executar job no rodapé; a execução abre com o job selecionado. |
| P23 | Inspetor de Execução | Estado/ID, alerta de falha, Contexto, início/duração/runner/tentativa, linha do tempo e erro registrado. |
| P24 | Ações do inspetor de Execução | Fechar detalhes e Tentar novamente para falhas; reconciliar a mesma execução retornada pela API. |
| P25 | Modal Executar job | Seletor de job, entradas global/linha/inspetor, Cancelar, envio real e abertura da execução aceita. Payload avançado continua disponível. |
| P26 | Busca global | Modal, resultados de páginas/jobs, nome e ID, ícones, seleção e fechamento equivalentes; preservar teclado e acesso a todos os resultados. |
| P27 | Feedback global | Toast no posicionamento do protótipo, fechamento manual, anúncio acessível e expiração de mensagens transitórias. |
| P28 | Banner de Capacidade | Identidade real do nó, contexto e estado; os dados do banner e dos runners pertencem ao mesmo nó respondente. |
| P29 | Resumo de Capacidade | Slots ocupados, utilização e quantidade de runners, com denominadores corretos e estados de indisponibilidade. |
| P30 | Distribuição de trabalho | Linhas, descrições e barras dos runners na proporção da referência; representar saturação/fila corretamente. |
| P31 | Limites de throughput | Coluna lateral com nome, máximo, janela e descrição; escopo do cluster explícito; ajustes reais acessíveis pelo detalhe. |
| P32 | Mobile e teclado | Menu lateral modal, header compacto, métricas em duas colunas, empilhamento, colunas responsivas, inspetor em tela cheia e retorno de foco. |
| P33 | Rodapé e demonstração | Reproduzir o rodapé; manter integralmente avisos e Restaurar demonstração na rota demonstrativa, isolados das operações reais. |

## Etapa 0 — Congelar a referência e os cenários

**Resultado:** especificação verificável, com cada ID da matriz associado a evidência.

1. Registrar a versão dos quatro arquivos de referência e capturas das quatro telas, dois inspetores, modal de execução, busca, menu móvel, vazio e toast.
2. Capturar desktop 1440×900 e 1920×1080; tablet 1024 e 768 px; celular 390 e 320 px. Conferir ainda as transições em torno de 760 e 1000 px.
3. Montar dados determinísticos de teste correspondentes ao protótipo, por um adaptador de testes, para comparar conteúdo, espaçamento e quebra de linha nas mesmas condições.
4. Registrar como cenários complementares os seis estados reais, nomes longos, dados ausentes, erros e limites acima da capacidade.
5. Definir o modo operacional e o demonstrativo como fontes de dados distintas. Fixtures ficam fora do caminho de dados de produção.
6. Definir a carga de referência e os critérios mensuráveis de performance: versões de JDK/bancos, recursos disponíveis, volume e distribuição dos dados, concorrência, duração, aquecimento, repetições e limites de latência, vazão, erros e consumo. Registrar a baseline anterior à primeira alteração de backend e preparar a matriz de evidências por banco.
7. Definir navegador/versão, sistema, fontes, viewport, idioma, fuso e relógio das capturas automatizadas; associar cada cenário visual aos itens P01–P33. Definir também os perfis de dispositivo/rede, carga e orçamentos de performance do navegador.
8. Inventariar versões e layouts de dados existentes, registrar a estratégia de atualização/recuperação antes de alterar schema e definir os cenários de falha, permissões da aplicação hospedeira e correlação que acompanharão as entregas.

**Aceite:** todas as telas e interações têm referência, fonte de dados, destino da ação e critério de verificação; nenhum componente da matriz fica sem etapa responsável. Carga, baseline e limites de performance estão definidos para iniciar as mudanças de backend. Referências visuais, orçamentos do navegador e estratégia de dados estão registrados antes das alterações correspondentes.

## Critérios obrigatórios por alteração — JVM e bancos de dados

Os critérios **G-JVM** e **G-DB** se aplicam durante todas as etapas, inclusive correções posteriores à primeira implementação. Cada entrega/PR deve identificar as operações afetadas e vincular seu relatório de performance. Não basta executar uma única avaliação no encerramento do projeto. Esta seção define trabalho a implementar e executar; não afirma que as verificações já estão automatizadas ou aprovadas.

### G-JVM — Análise e tuning para toda alteração de backend

Aplica-se a alterações em API, REST, engine, stores, integrações, dependências, configuração e empacotamento que afetem o backend. O ciclo é obrigatório mesmo quando a alteração parece pequena ou não muda SQL.

1. **Registrar o ambiente efetivo:** revisão do código, fornecedor/versão/build do JDK, opções recebidas pela JVM, coletor, heap, CPU e memória disponíveis/limitadas, configuração de threads, pools, runners e concorrência. Conferir as opções em execução, além dos arquivos de configuração. Usar o JDK suportado pelo projeto; este plano não implica atualização de versão.
2. **Medir antes e depois:** executar o cenário afetado com a mesma carga, dados e recursos, distinguindo aquecimento, regime estável e inicialização quando afetada. Usar repetições e registrar a variação; uma amostra isolada não fecha o critério. Para operações novas, comparar o custo adicional no sistema com a baseline e conferir o orçamento definido para a nova operação.
3. **Investigar a JVM:** coletar evidências de CPU, memória residente e heap/live set, taxa de alocação, frequência/tempo/pausas de GC, threads e contenção, combinadas com latência p50/p95/p99, vazão, erros e timeouts. Prever gravações JFR e logs de GC nos cenários; complementar com profiling de CPU/alocação, memória nativa ou compilação quando necessário para explicar o resultado. Identificar o escopo de cada medição, especialmente quando a alocação cobre apenas algumas threads.
4. **Realizar tuning orientado pelas medições:** formular uma hipótese, isolar uma variável por experimento, ajustar código/configuração conforme a causa e repetir a comparação com ordem balanceada entre baseline e candidato. Avaliar heap e memória fora dele, coletor e pausas, concorrência, filas e pools conforme as evidências. Cada ajuste deve indicar o efeito esperado, custo associado e forma de reversão; não adotar um conjunto genérico de flags ou aumentar recursos sem demonstrar o efeito.
5. **Validar o sistema completo:** medir o dashboard em uso simultâneo ao agendamento e à execução de jobs, incluindo consultas históricas, polling/SSE e paginação. Verificar vazão, atraso de disparo, ocupação, estabilidade de memória e erros. Incluir ensaio prolongado ou de ciclo de vida quando a mudança afetar retenção, recursos, caches, inicialização ou encerramento.
6. **Concluir explicitamente:** registrar os ajustes aplicados e os resultados, ou justificar com medições que a configuração atual permanece adequada. Tuning obrigatório não exige alterar flags quando elas já atendem ao cenário. Ausência de evidência ou resultado inconclusivo mantém G-JVM pendente.

**Aceite G-JVM:** comportamento correto, metas de desempenho atendidas e ausência de regressões fora dos limites definidos antes do experimento, considerando a variação observada. Relatório deve informar configurações anterior/final, resultados, limitações e condições de reversão. Não declarar melhoria geral a partir de um único microbenchmark ou apenas de um build aprovado.

### G-DB — Planos de execução e performance em cada banco suportado

Aplica-se a mudanças em SQL, schema, índices, migrações, estatísticas, transações, isolamento, retenção, pool/driver e padrões de acesso. Inclui mudanças de filtros, ordenação, projeções, contagens, agregações e paginação, mesmo sem alteração de DDL. Cobrir **cada consulta/operação afetada e suas variantes relevantes de parâmetros em cada um dos quatro bancos**. Uma mudança específica de dialeto deve ainda verificar compatibilidade e ausência de regressão nos demais.

1. Registrar engine/versão, driver, configuração, isolamento, schema/índices e caminho aplicação → DataSource/pool → banco utilizado. Preparar dados representativos de tamanho, distribuição, seletividade, estados e retenção; cobrir valores comuns e extremos, histórico 1h/6h/24h, filtros combinados e avanço de páginas quando aplicáveis.
2. Capturar SQL e parâmetros representativos, plano estimado e plano real/estatísticas de execução disponíveis na versão alvo, antes e depois. Guardar o artefato original e a análise; explicar diferenças entre estimativas e linhas efetivamente processadas, scans/seeks, índices, joins, agregações, ordenações, leituras e uso de memória/disco. Uma limitação de instrumentação deve ser explícita e acompanhada de medição equivalente; não dispensa a análise do banco.
3. Medir tempo de execução e consumo completo do resultado, latência da operação na aplicação, número de statements, linhas/bytes retornados, CPU, I/O, waits, locks, deadlocks e pressão no pool. Separar espera por conexão de execução SQL e de transferência/mapeamento. Comparar janelas e cargas equivalentes; custo estimado de planos de engines diferentes não é uma unidade comum de performance.
4. Avaliar leituras e escritas sob concorrência com o scheduler: índices adicionais também têm custo de armazenamento e manutenção, e alterações de transação podem mudar contenção e correção. Para migrações, medir duração, bloqueios, backfill, crescimento de dados/logs e compatibilidade durante atualização e reversão.
5. Ajustar consultas, índices, acesso, transações ou configuração com hipótese e resultado comprovados; repetir planos e medições depois de cada ajuste relevante. Ferramentas que executam a consulta devem usar ambiente de teste controlado e dados representativos, com os efeitos de escrita previstos no cenário.

| Banco | Evidências específicas a planejar, conforme a versão alvo |
| --- | --- |
| H2 | Plano, escolha de índices, estatísticas de execução disponíveis, tempos e consumo com o modo de persistência/configuração adotado. Validar consultas e concorrência; resultados H2 não substituem os outros bancos. |
| PostgreSQL | Plano estimado e real, linhas/loops, buffers/leituras, ordenações e arquivos temporários; correlacionar locks, estatísticas, WAL e efeitos de retenção/manutenção quando afetados. |
| MySQL | Plano estimado e análise real disponível, índices/cardinalidades, linhas/loops, ordenações e tabelas temporárias; correlacionar buffer pool, redo/undo e locks do InnoDB quando afetados. |
| SQL Server | Plano estimado e real, estimativas versus linhas, leituras lógicas/físicas, CPU e duração; investigar waits/locks, concessões de memória, spills/tempdb, estatísticas e sensibilidade a parâmetros quando afetados. |

**Aceite G-DB:** evidências e conclusão separadas para H2, PostgreSQL, MySQL e SQL Server, cobrindo as operações afetadas, a semântica transacional e os limites de performance definidos. Testes de compatibilidade ou aprovação em um banco não aprovam os demais. Banco indisponível, plano sem análise ou benchmark ausente mantém o critério pendente. G-DB só pode ser marcado como não aplicável quando a alteração não muda persistência nem seu padrão de uso, com justificativa registrada.

### Evidências, ferramentas existentes e acompanhamento

Reaproveitar as orientações de [tuning](../10-performance/tuning.md), [benchmarks](../10-performance/benchmarks.md) e o módulo [mohs-benchmark](../../mohs-benchmark). Os cenários existentes de API, latência de overview e planos de consultas são pontos de partida; ampliar a cobertura para os novos contratos, carga combinada e consultas deste plano.

O `ProgrammaticApiPerformanceScenario` já oferece medições comparativas e informações de ambiente; respeitar o escopo dos contadores. O `BindingQueryPlanScenario` já captura planos para PostgreSQL, MySQL e SQL Server, mas não cobre automaticamente as novas consultas. O `ScenarioBackend` desses cenários ainda não inclui H2: adicionar suporte ou um cenário equivalente antes de declarar G-DB concluído. Também prever a integração das capturas JFR/logs de GC e do armazenamento de artefatos; não presumir que já estejam automatizados.

Os testes `*Scenario` são opt-in e precisam de execução explícita; `mvn test` comum não executa esses cenários. Configurar a seleção de cenário e banco na validação, conferindo a cobertura real do harness. Medir um banco por execução, sem colocar engines concorrentes no mesmo host e contaminar a comparação; corrigir a documentação de cobertura junto à extensão dos cenários.

Registrar o relatório de cada alteração em `docs/reviews/performance/<id-da-alteracao>/README.md`, com links para artefatos brutos no armazenamento de testes/CI. Evitar versionar arquivos volumosos ou dados sensíveis. O relatório deve conter revisão baseline/candidata, operações e SQL afetados, versões/configuração efetiva, dados/carga, comandos reproduzíveis, duração/aquecimento/repetições, resultados antes/depois, análise dos planos, hipóteses/ajustes, limitações, responsável e reversão.

| Verificação por alteração | Estado inicial | Evidência para concluir |
| --- | --- | --- |
| G-JVM | Pendente quando houver alteração de backend | Comparação, profiling e conclusão de tuning para as operações afetadas |
| G-DB / H2 | Pendente quando houver alteração de persistência | Planos, medições e análise específicas do H2 |
| G-DB / PostgreSQL | Pendente quando houver alteração de persistência | Planos, medições e análise específicas do PostgreSQL |
| G-DB / MySQL | Pendente quando houver alteração de persistência | Planos, medições e análise específicas do MySQL |
| G-DB / SQL Server | Pendente quando houver alteração de persistência | Planos, medições e análise específicas do SQL Server |

Prever a execução reproduzível desses cenários e a publicação dos relatórios no fluxo de CI/validação antes de concluir cada entrega. Os limites de aprovação serão definidos na Etapa 0 por operação/carga; não inventar percentuais universais. Resultado reprovado ou inconclusivo exige investigação e nova evidência, mantendo a entrega pendente. A validação integrada final complementa, mas não substitui, essas verificações por alteração.

## Critérios complementares de entrega

Aplicar as verificações às alterações pertinentes durante a implementação e consolidá-las em E7. Cada relatório identifica revisão, ambiente, cenário, resultado e artefatos. Ausência de execução é pendência; não equivale a aprovação. Registrar os resultados em `docs/reviews/frontend-parity/<id-da-alteracao>/README.md`, com links para capturas, diferenças visuais, medições e logs no armazenamento de testes/CI. Relatórios de JVM/banco podem ser referenciados, sem duplicar as mesmas evidências.

### G-VISUAL — Regressão visual automatizada

1. Adicionar testes de navegador com Playwright e comparação de capturas nas quatro telas, inspetores, modal de execução, busca global, menu móvel e estados relevantes. O script atual `npm test` executa testes Node; a suíte visual precisa de comando e execução de CI próprios.
2. Usar as referências congeladas na Etapa 0, com dados determinísticos, relógio/fuso controlados, fontes carregadas, escala de tela e ambiente fixos. As capturas esperadas devem representar o protótipo; não gerar a primeira baseline simplesmente a partir da implementação candidata.
3. Executar os cenários afetados em cada PR e a matriz completa antes da entrega. Guardar referência, resultado e imagem de diferenças. Limitar tolerâncias ao ruído de renderização documentado; não mascarar texto, dimensões ou controles que fazem parte da paridade.
4. Revisar mudanças de baseline junto ao requisito que as motivou. Atualizar snapshots apenas para fazer o teste passar não conclui o critério. A comparação de imagens acompanha os testes de interação, foco e acessibilidade previstos nas etapas.

**Aceite G-VISUAL:** cenários associados aos P01–P33 executados nas dimensões previstas, sem desvio de conteúdo, geometria ou estado em relação à referência aprovada. Capturas e diferenças permitem conferir o resultado. A ferramenta e suas condições de reprodução estão descritas na [documentação oficial de comparações visuais do Playwright](https://playwright.dev/docs/test-snapshots).

### G-WEB — Performance percebida no navegador

1. Medir o build de produção com backend real de teste, dados representativos e perfis de dispositivo/rede definidos em E0. Separar primeiro carregamento, cache aquecido e navegação entre rotas; registrar versões, duração, repetições e variabilidade.
2. Medir carregamento, resposta aos controles e estabilidade visual, usando [Web Vitals](https://web.dev/articles/vitals) onde aplicáveis. Complementar com tempos específicos de busca, abertura de inspetor, troca de período e renderização de tabelas; indicar o evento inicial e quando o resultado fica visível e utilizável. Resultados de laboratório não comprovam a experiência da população em produção.
3. Acompanhar tamanho transferido de JavaScript/fontes, tarefas longas, volume de requisições, quantidade de linhas/elementos mantidos e consumo de memória durante navegação, acumulação de páginas e uso prolongado de polling/SSE. Verificar liberação de assinaturas e recursos após fechar detalhes ou mudar de rota.
4. Comparar antes/depois nas alterações que afetem a experiência da UI, inclusive respostas do backend, dentro dos orçamentos definidos antes da medição. Investigar crescimento de memória/DOM e lentidão conforme aumentam histórico e páginas carregadas.

**Aceite G-WEB:** operações dentro dos orçamentos definidos por cenário, sem regressão além da variação admitida e sem crescimento de recursos inexplicado no ensaio prolongado. O relatório contém medições e limites; build aprovado ou nota agregada de uma ferramenta não substitui os tempos das operações.

### G-PACOTE — Validação do artefato distribuído

1. Iniciar uma aplicação hospedeira de teste com o JAR `mohs-ui` contendo o frontend compilado de produção e os módulos candidatos. Identificar a revisão e os artefatos exatos utilizados; realizar a validação final sobre os mesmos artefatos preparados para distribuição.
2. Exercitar as quatro telas, entrada por URL profunda, atualização da página com filtros/inspetor, Voltar/Avançar, fontes, chunks carregados por rota e caminhos personalizados de UI/API. Testar também a atualização com cache da versão anterior, bootstrap de configuração e obtenção do token CSRF. Conferir erros de carregamento, console e respostas de recursos, além de pelo menos um fluxo operacional completo.
3. Repetir os cenários relevantes com a configuração de segurança da aplicação hospedeira, incluindo sessão, permissões e CSRF. Reaproveitar os testes existentes e acrescentar essa verificação com o bundle real: o [teste atual de autoconfiguração](../../mohs-spring-boot-starter/src/test/java/io/mohs/autoconfigure/MohsUiAutoConfigurationTest.java) usa recursos simulados para validar as condições de ativação.

**Aceite G-PACOTE:** a aplicação iniciada com os JARs candidatos serve e opera a UI completa nos caminhos padrão e personalizados, com recursos carregados e controles de acesso preservados. Registrar comandos, artefatos, cenários e resultados; executar com o servidor de desenvolvimento não satisfaz este critério.

### G-MIGRACAO — Atualização e recuperação de dados

1. Antes de modificar schema ou formato persistido, definir origem/destino suportados, compatibilidade entre versões de aplicação e banco, dados a preservar, valores antigos sem os novos campos e necessidade de parada/drenagem. A [documentação atual](../06-data/migrations.md) não estabelece contrato de upgrade: reaplicar o instalador canônico não converte layouts anteriores.
2. Implementar e ensaiar o procedimento escolhido em cópias de teste populadas de H2, PostgreSQL, MySQL e SQL Server, além da instalação vazia. Conferir IDs, estados, tentativas, agendamentos, retenção, recibos de idempotência, relações e integridade antes/depois. Vincular tempo, locks e custo da migração ao relatório G-DB.
3. Ensaiar interrupção e recuperação da atualização, backup e restauração, incluindo a retomada controlada de workers. Definir previamente tempo de recuperação e perda de dados admissíveis; conferir o tratamento de escritas ocorridas depois do backup e das execuções em andamento. Reverter o binário não garante compatibilidade com o schema alterado; restaurar o banco não desfaz efeitos externos já produzidos pelos handlers. Registrar a reconciliação necessária antes de retomar trabalho que possa repetir esses efeitos.
4. Registrar procedimento de avanço e retorno, verificações e ponto a partir do qual o retorno exige restauração ou correção adiante. Coexistência de versões durante atualização só pode ser declarada quando estiver explicitamente suportada e testada; caso contrário, documentar a janela de parada necessária.

**Aceite G-MIGRACAO:** atualização e recuperação reproduzidas nos quatro bancos, preservação dos dados conferida e tempos/perdas dentro dos limites definidos. A estratégia deve estar fechada antes da implementação da mudança de dados. Sem mudança de schema/formato persistido, registrar não aplicabilidade; G-DB continua obrigatório quando houver alteração de consultas ou padrão de acesso.

### G-FLUXOS — Falhas durante operações reais

1. Simular perda da resposta depois de o backend aceitar “Executar job”. Reenviar a mesma intenção para o mesmo job com a mesma chave/payload, enquanto o recibo de idempotência estiver válido, e verificar o mesmo ID retornado e uma única execução criada para aquela intenção. Testar também a expiração do recibo, sem apresentar deduplicação como garantia ilimitada. A UI distingue aceitação de conclusão e recupera o estado confirmado pelo servidor. Não deduzir dessa verificação uma garantia geral de execução única do handler em falhas do cluster.
2. Testar clique repetido, timeout, cancelamento da espera, reconexão SSE e mudança remota durante execução, pausa/retomada, retry, reagendamento e ajuste de limites. Conferir o estado persistido e o apresentado; não exibir sucesso sem confirmação nem reenviar mutações automaticamente após reconexão. O retry manual de execução rearma a mesma execução e não utiliza `Idempotency-Key`: após resposta incerta, reconciliar o estado antes de decidir por novo envio, conforme o [contrato de idempotência](../03-functional/idempotency.md).
3. Testar sessão expirada, autenticação e permissões de leitura/operação fornecidas pela aplicação hospedeira, inclusive acesso direto à API e token CSRF ausente/inválido. Uma operação negada não modifica estado. O plano não introduz um sistema próprio de usuários/papéis.
4. Automatizar a interrupção no ponto de falha relevante, com backend real, dados de teste e evidência de requisições/estado. Reutilizar [RunJobDialog](../../mohs-ui/frontend/src/components/RunJobDialog.tsx) e a proteção de idempotência existente ao migrar o fluxo visual.

**Aceite G-FLUXOS:** resultados persistidos e feedback da UI coincidem nos cenários de sucesso, rejeição, resposta perdida e recuperação. Mesma intenção para o mesmo job não cria execução adicional enquanto o recibo de idempotência estiver válido; ações sem permissão não têm efeito. Falha parcial fica visível e permite recuperação conforme o contrato da operação.

### G-OBS — Correlação entre solicitação, execução e diagnóstico

1. Definir o vínculo entre solicitação da API, intenção aceita, `executionId`, tentativa, nó e operações de persistência. Distinguir execução manual de disparo agendado, que pode não ter uma solicitação HTTP de origem; distinguir também reenvio idempotente de nova tentativa de execução. Representar vários requests associados à mesma execução e operações de persistência em lote associadas a várias execuções, sem atribuir artificialmente toda a duração do lote a uma única execução.
2. Reaproveitar IDs/logs existentes e o ponto de extensão `ExecutionInterceptor`. A [integração atual](../09-observability/health-and-diagnostics.md#tracing) não propaga contexto pelo enqueue nem cria spans automaticamente. Planejar transporte/persistência e compatibilidade do contexto quando necessários, sem alterar silenciosamente o payload de negócio ou tornar um provedor de telemetria obrigatório para aplicações hospedeiras.
3. Associar o trabalho assíncrono à origem com contexto/correlação explícitos; tentativas e nós devem continuar distinguíveis. Se forem usados traces, modelar os vínculos entre operações conforme a [documentação do OpenTelemetry](https://opentelemetry.io/docs/concepts/signals/traces/). Identificar consultas e intervalos relevantes sem registrar credenciais, tokens, payloads completos ou parâmetros sensíveis; manter IDs de alta cardinalidade fora de rótulos de métricas.
4. Demonstrar a investigação de execução aceita, sucesso, falha e retry, incluindo execução em outro nó. Verificar amostragem/limites de cobertura, limpeza de contexto entre tarefas e funcionamento com telemetria indisponível ou desabilitada. Isolar falhas da instrumentação sem suprimir exceções reais do handler; uma falha no interceptor pode afetar a tentativa e precisa ser coberta pelo teste. Medir o custo da instrumentação em G-JVM/G-DB quando aplicável.

**Aceite G-OBS:** a partir de um ID de execução de teste, localizar origem conhecida, tentativas/nós e evidências de persistência relacionadas, sem confundir operações concorrentes ou expor dados sensíveis. Vínculos históricos desconhecidos e lacunas de amostragem são explícitos. Telemetria não altera o resultado da operação nem impede a aplicação de funcionar quando o coletor está indisponível.

## Etapa 1 — Contratos e dados para todos os componentes

**Resultado:** o backend suporta a informação exibida no protótipo, com consultas limitadas e sem uma chamada de detalhe por linha.

| Contrato a completar | Implementação planejada | Critério de aceite |
| --- | --- | --- |
| Histórico 1h/6h/24h | Nova leitura de atividade agregada pela fachada `Mohs`, separada do snapshot SSE de baixo custo; buckets e totais no mesmo instante de referência. | Gráfico e indicadores permanecem corretos após recarregar; 6h/24h realmente consultam essas janelas. |
| Metadados de job | Descrição e responsável opcionais na configuração/registro e no read model; nome já existe. Distinguir responsável de negócio do nó proprietário de uma execução. | Busca e inspetor apresentam valores configurados; registros antigos têm fallback explícito. |
| Última execução do job | Projeção agregada por job a partir do último início efetivo disponível, incluindo tentativa manual posterior. | Última execução não é confundida com próximo disparo nem com o maior ID de criação. |
| Projeção de execução | Nome do job, runner efetivamente utilizado, início e fim da tentativa, número da tentativa e duração calculável; listar sem transportar stacktraces. | Todas as colunas são preenchidas com dados verdadeiros; quantidade de consultas não cresce por linha. |
| Contexto e linha do tempo | Expor os marcos reais necessários de agendamento, início e resultado, inclusive tentativa corrente e espera por retry. | A timeline representa a tentativa/estado correto; passos desconhecidos não aparecem como concluídos. |
| Pesquisa e paginação | Busca textual normalizada, direção ASC/DESC, cursor determinístico com desempate, total e contagens por estado. | Filtros, contador e páginas usam o mesmo escopo; ordenar não significa inverter apenas a página carregada. |
| Nó e runners | Leitura identificada por `nodeId`, estado e `asOf`, vinculando as métricas ao nó que respondeu. Distinguir execução ativa de fila quando necessário. | O banner não deduz a identidade escolhendo um item arbitrário de `/nodes`; slots ocupados têm significado correto. |
| Descrições de runners e limites | Metadados opcionais configuráveis nas declarações/read models. | A apresentação usa conteúdo real e continua completa quando a descrição não foi informada. |

A janela de `/overview` atualmente é limitada a uma hora (`mohs-rest/.../overview/OverviewController.java:56`). Trocar o texto do seletor não fornece os períodos maiores. A leitura histórica proposta retorna, no mínimo: intervalo solicitado, `asOf`, duração dos buckets, escopo, definição da métrica, cobertura/completude, totais e buckets de concluídas/falhas. As 24 observações por janela do protótipo servem de referência visual, respeitando granularidade e custo de consulta.

Manter explícita a semântica atual: execuções retidas que estão em `SUCCEEDED`/`FAILED`, filtradas pelo término, conforme `mohs-api/.../ThroughputReading.java:27`. Falhas intermediárias de tentativas e cancelamentos não entram nessa taxa de sucesso. Retry manual pode retirar uma execução do total de falhas até um novo término. Sucesso com denominador zero é indisponível. Totais e buckets devem ser produzidos de forma coerente na mesma leitura.

A cobertura do histórico depende da retenção. Ela deve vir de metadados confiáveis de criação/limpeza, e não do primeiro registro encontrado. Intervalo sem cobertura é desconhecido; intervalo coberto sem ocorrências é zero. Ajustar a retenção necessária para 24h e apresentar a cobertura parcial durante a formação do histórico.

Para contagens e “Carregar mais”, definir um limite de leitura estável e uma política explícita para mudanças de estado durante a consulta. Novas execuções não devem alterar silenciosamente a ordem de páginas já carregadas. Congelar a lista durante exploração e oferecer atualização intencional; contagem e linhas exibidas precisam informar o mesmo escopo e momento.

Implementar através de `mohs-api` → `mohs-engine`/store → `mohs-rest`, respeitando a dependência do REST somente na fachada pública. Preservar consumidores atuais com contratos aditivos ou uma nova projeção opt-in. Planejar compatibilidade de registros, builders e construtores públicos, migração dos dados e retorno explícito de campos históricos indisponíveis. Exercitar os dialetos H2, PostgreSQL, MySQL e SQL Server nas consultas afetadas.

**Aceite:** testes de contrato, leitura, ordenação, fronteiras temporais, retry, retenção, nós distintos e compatibilidade; G-JVM concluído por alteração de backend e G-DB concluído nos quatro bancos para cada alteração de persistência. Mudanças de schema/formato incluem G-MIGRACAO; novos caminhos operacionais incluem a correlação G-OBS. O mecanismo de agendamento não sofre regressão para servir o dashboard.

## Etapa 2 — Componentes visuais, shell e português

**Itens:** P01–P06, P20, P27, P32–P33.

1. Reproduzir tokens e medidas do CSS do protótipo nos componentes reais. A referência inclui marca com altura de 86 px, header de 64 px, gutter desktop de 42 px, título de 32 px, painéis de 9 px de raio e inspetor de 466 px.
2. Criar composição reutilizável para cabeçalho com ações, faixa de métricas, painel de lista com toolbar interna, tabs de filtro, estado, atenção, barras de capacidade e inspetor com rodapé fixo. Manter componentes específicos de dados separados da apresentação.
3. Aplicar ícones e badges do protótipo aos seis estados reais. A cor acompanha texto/ícone; `RETRY_WAITING` e `CANCELLED` recebem apresentações consistentes.
4. Centralizar textos e formatação pt-BR. Traduzir componentes reais, mensagens próprias, calendário e rótulos acessíveis. Preservar o detalhe técnico do erro retornado pelo servidor.
5. Criar rota `/capacity`; URLs anteriores continuam funcionando e levam à seção/detalhe correspondente. Preservar query strings, identificação de inspetores e base configurável.
6. Reproduzir movimento e breakpoints da referência, com foco visível, preferência por movimento reduzido e controles de toque confortáveis.
7. Incorporar feedback global; mensagens transitórias de sucesso seguem a duração de cinco segundos do protótipo, com fechamento manual. Erros que exigem correção continuam acessíveis no contexto da operação.

**Arquivos centrais:** `src/index.css`, `AppLayout`, `AppSidebar`, `SiteHeader`, `Layout`, `Panel`, `Badge`, `DataTable`, `Drawer`, `router.tsx` e formatadores.

**Aceite:** shell e componentes lado a lado com a referência; navegação e idioma uniformes; sem alteração acidental de URL, foco ou conexão.

## Etapa 3 — Visão geral completa

**Itens:** P04, P07–P11. Depende das etapas 1 e 2.

1. Substituir a faixa principal atual de seis indicadores pelos quatro indicadores do protótipo, com seus denominadores e descrições.
2. Ligar 1h/6h/24h ao mesmo estado de consulta usado pelos indicadores e pelo gráfico. Preservar a seleção na navegação; reconciliar respostas atrasadas ao trocar a janela.
3. Reproduzir o gráfico de contagens e a área azul. Falhas aparecem no total/tooltip como na referência; taxa por segundo e gauges atuais continuam acessíveis entre diagnósticos avançados.
4. Usar coluna de atenção de 292 px, passando a 330 px em telas grandes; empilhar abaixo de 1000 px conforme o protótipo.
5. Mostrar falhas e jobs pausados com nomes, motivos, contador verdadeiro e links corretos. O conjunto de atenção compreende execuções retidas atualmente em FAILED e jobs atualmente pausados; assim como no protótipo, trocar o período do gráfico não muda esse conjunto. Consultar inicialmente até cinco falhas mais recentes e cinco jobs pausados, com totais separados calculados no mesmo escopo. O contador representa o total combinado, não o tamanho da amostra. Quando truncada, a lista informa a quantidade exibida e oferece acesso às listagens correspondentes já filtradas. A cardinalidade limitada evita carregar todo o histórico no dashboard. Capacidade compacta ocupa a base da coluna.
6. Inserir Últimas execuções abaixo da área de atividade, com cinco linhas e todos os filtros e atalhos demonstrados. “Ver todas” abre o histórico padrão, limpando busca e estado locais, como faz `navigate()` no protótipo; links diretos com filtros explícitos continuam funcionando.
7. Realocar Próximos disparos, throughput técnico e saúde dos nós para detalhes/seções avançadas apropriadas, preservando o acesso.

**Aceite:** os três períodos, quatro indicadores, gráfico, atenção, barras e últimas execuções coincidem com a referência e com os dados da API; zero, parcial e erro têm apresentação própria.

## Etapa 4 — Jobs, ações inline e execução global

**Itens:** P12–P14, P19, P21–P22, P25–P26. Depende das etapas 1 e 2.

1. Aplicar a hierarquia nome/ID e as cinco colunas da referência. Colunas técnicas adicionais ficam nas preferências avançadas. Versionar/mapear preferências antigas para o novo modelo, com restauração do padrão disponível.
2. Levar busca e estado para dentro do painel e incluir todos os campos pesquisáveis do protótipo, com normalização de acentos.
3. Implementar ações por linha com estado pendente individual e reconciliação após confirmação do servidor. Pausar agenda mantém a possibilidade de execução manual.
4. Recompor o inspetor: nome e descrição no cabeçalho; status/responsável, Agendamento, Configuração e Execuções recentes no corpo; ações no rodapé.
5. Usar a consulta existente de execuções do job para os registros relacionados; abrir cada execução mantendo retorno ao contexto anterior.
6. Criar o fluxo global Executar job nas quatro páginas e reutilizar o mesmo modal para linha/inspetor. Selecionar job, apresentar campos obrigatórios, manter payload avançado e permitir cancelar sem mutation.
7. Reutilizar idempotência, validação e resposta aceita do fluxo existente. Após o envio aceito, abrir o identificador real de execução; mensagens descrevem aceitação/fila, sem antecipar conclusão.
8. Dar à busca global a composição da referência, com português, resultado por nome/ID e suporte de teclado existente.

**Aceite:** executar, pausar, retomar, buscar e abrir históricos funcionam em todos os pontos demonstrados, com tratamento de lista vazia, falha, conflito e clique repetido.

## Etapa 5 — Histórico e inspetor de execuções

**Itens:** P15–P19, P23–P24. Depende das etapas 1 e 2; compartilha tabela com a etapa 3.

1. Reproduzir célula Job/execução, Status, Início, Duração, Runner e ícone de detalhe. Definir Início como início efetivo da tentativa e duração como tempo dessa tentativa; tempo em fila é outro dado.
2. Reproduzir tabs e busca dentro do painel; manter calendário, filtros adicionais e visualizações salvas na expansão avançada. O contador de Falhas usa busca/período comuns, sem ficar restrito às linhas carregadas.
3. Implementar ordenação global e Carregar mais em lotes de oito. Reiniciar o cursor ao mudar busca, estado, intervalo ou ordenação; evitar duplicações; preservar estabilidade durante a leitura.
4. Reproduzir o inspetor com alerta, Contexto, timeline e erro registrado. A timeline corresponde aos marcos conhecidos da execução/tentativa atual; informações da última tentativa anterior permanecem identificadas.
5. Repetir usa a API real, que rearma a mesma execução. Número de tentativa e conclusão só mudam quando confirmados pelo servidor. Tratar 409 quando o estado já mudou.
6. Conservar cancelamento cooperativo e dados técnicos em ações/detalhes avançados. A confirmação aceita de cancelamento não é apresentada como término instantâneo.
7. Manter horários relativos atualizando durante a pausa e horário da consulta fixo; erro longo tem quebra de texto/rolagem e cópia acessível.

**Aceite:** busca encontra registros fora da primeira página; ASC/DESC percorrem o conjunto sem saltos indevidos; nomes, duração e runner histórico são corretos; todos os seis estados têm conteúdo e ações válidos.

## Etapa 6 — Capacidade unificada

**Itens:** P28–P31. Depende das etapas 1 e 2.

1. Criar banner do nó com identidade, contexto e disponibilidade reais.
2. Reproduzir os três indicadores de Slots ocupados, Utilização e Runners. Usar leituras do mesmo nó e instante; distinguir fila CPU de tarefas executando antes de chamar o resultado de slots ocupados.
3. Montar Distribuição de trabalho à esquerda e Limites de throughput à direita, com proporções, divisórias, descrições e barras da referência.
4. Reaproveitar os dados reais de limites do cluster. Manter ajuste de máximo/janela, erro, conflito remoto e aviso de duração da alteração no inspetor de política.
5. Disponibilizar saúde dos demais nós e informações detalhadas de filas/saturação em contexto avançado, preservando o significado local versus cluster.

**Aceite:** tela corresponde ao protótipo; ausência de runners, capacidade zero, excesso de fila e nó indisponível não produzem percentuais inválidos nem aparência de saúde falsa; URLs anteriores continuam úteis.

## Etapa 7 — Validação final e integração

**Itens:** todos os P01–P33. Depende de todas as etapas anteriores.

- Executar a matriz automatizada G-VISUAL contra as capturas de referência com dados determinísticos: composição, colunas, ordem, dimensões, fonte, linha do gráfico, ações, estados e comportamento responsivo. Revisar os artefatos de diferenças.
- Repetir fluxos com backend real em ambiente de teste: execução manual, payload obrigatório, pausa/retomada, retry, cancelamento, reagendamento, filtros, paginação, busca global, seleção de períodos e alteração de limites.
- Verificar teclado, Escape, foco após abertura/fechamento, leitores de tela nos controles, contraste, movimento reduzido, zoom e toque. Inspecionar desktop e 320/390/768/1024 px, incluindo as transições dos breakpoints.
- Testar loading, vazio, erro parcial, offline, reconexão SSE, resposta atrasada, registro removido, mudança remota e falha de armazenamento de preferências.
- Conferir isolamento entre demonstração e produto, API/UI em caminhos não padrão, URLs compartilhadas, Voltar/Avançar e atualização da página com inspetor aberto.
- Executar os testes frontend existentes e novos testes de comportamento/contrato; `npm run build`, `npm test` e `npm run prototype:build`. Executar os testes Java/JDBC e verificações do reator pertinentes aos módulos e contratos alterados.
- Conferir os relatórios G-JVM e G-DB de todas as alterações e repetir a carga integrada final com dashboard e scheduler simultâneos. Validar histórico 1h/6h/24h, paginação crescente, concorrência e retenção; manter resultados e planos separados por banco. Mudanças posteriores às medições exigem revalidação dos cenários afetados.
- Executar G-WEB com os dados/cargas definidos, incluindo uso prolongado e navegação; manter carregamento por rota/gráfico e fontes locais. Comparar operações visíveis e consumo com os orçamentos, além do tamanho do bundle.
- Executar G-PACOTE com a aplicação hospedeira e os JARs candidatos, registrando os artefatos utilizados e os testes nos caminhos padrão/personalizados.
- Conferir G-MIGRACAO para cada mudança de dados e os ensaios de recuperação nos quatro bancos. Verificar se versões/layouts do pacote final continuam cobertos pelos procedimentos testados.
- Executar G-FLUXOS com resposta perdida, reconexão, conflitos, sessão expirada e permissões da aplicação hospedeira; demonstrar G-OBS sobre os mesmos cenários, incluindo tentativa em outro nó e indisponibilidade da telemetria.
- Marcar cada ID da matriz com implementação, evidência e verificação. Desvio visual ou funcional pendente fica registrado e impede declarar paridade integral.

**Aceite final:** todos os elementos do protótipo estão presentes na experiência correspondente, todos os fluxos operacionais usam respostas reais, todas as dependências de dados estão entregues e a matriz está integralmente validada. Nenhuma alteração de backend fica sem G-JVM concluído e nenhuma alteração de persistência fica sem G-DB concluído nos quatro bancos; a carga integrada atende aos critérios de performance definidos.

G-VISUAL, G-WEB, G-PACOTE, G-FLUXOS e G-OBS também devem estar concluídos, assim como G-MIGRACAO para as mudanças de dados aplicáveis. Cada resultado deve apontar para evidências da revisão entregue; evidência de versão anterior só permanece válida quando as alterações seguintes não afetam o cenário. Nenhum desses critérios é considerado executado pela edição deste plano.

## Ordem de execução e entregas revisáveis

| Entrega | Conteúdo | Dependências |
| --- | --- | --- |
| E0 | Referência congelada, cenários, matriz detalhada, baseline/orçamentos de performance e estratégia de atualização/recuperação | Nenhuma |
| E1a | Metadados, projeções de jobs/execuções, timeline, pesquisa e cursores | E0 |
| E1b | Histórico agregado, cobertura e contagens consistentes | E0 |
| E1c | Nó respondente, ocupação/fila e metadados de capacidade | E0 |
| E2 | Componentes, shell, idioma, navegação e feedback | E0; pode avançar com adaptadores de teste enquanto E1 é implementada |
| E3 | Jobs, inspetor e execução global | E1a + E2 |
| E4 | Execuções, busca, ordenação, Carregar mais e inspetor | E1a + E2 |
| E5 | Visão geral com todos os blocos | E1a + E1b + E1c + E2; reutiliza a tabela de E4 |
| E6 | Capacidade unificada e integração das políticas | E1c + E2 |
| E7 | Comparação integral, regressão, JARs reais, ensaios de recuperação, correlação e documentação | E3 + E4 + E5 + E6 |

| Critério complementar | Preparação | Aplicação durante as entregas | Fechamento |
| --- | --- | --- | --- |
| G-VISUAL | Referências em E0; infraestrutura de testes em E2 | PRs com alteração visual/comportamental de E2–E6 | Matriz completa em E7 |
| G-WEB | Perfis, carga e orçamentos em E0 | Alterações de E1–E6 que afetem a UI, inclusive respostas do backend | Medição integrada em E7 |
| G-PACOTE | Preparar aplicação hospedeira/cenário a partir de E2 | Mudanças de empacotamento, recursos, roteamento e integração | JARs candidatos em E7 |
| G-MIGRACAO | Estratégia em E0 antes de mudar schema/formato | Cada mudança de dados em E1 e etapas posteriores, nos quatro bancos | Procedimentos e recuperação conferidos em E7 |
| G-FLUXOS | Cenários em E0 | Contratos em E1 e fluxos integrados em E3–E6 | Regressão completa em E7 |
| G-OBS | Modelo de correlação em E0 | Implementação e validação em E1; integração aos fluxos E3–E6 | Diagnóstico demonstrado em E7 |

Entregar em alterações pequenas e revisáveis, com critérios de aceite por componente. A migração visual e os contratos podem avançar em paralelo; a conclusão da UI integrada depende das leituras reais. Datas de entrega devem ser estimadas após fechar os contratos e medir o custo das consultas históricas, que concentram a maior incerteza técnica.

**Dependência transversal:** todas as entregas E1a–E7 que alterarem backend incluem G-JVM; alterações de persistência incluem também G-DB para os quatro bancos. Reservar tempo de implementação, infraestrutura de testes, coleta, análise e ajustes em cada entrega, inclusive suporte a H2 no harness e captura de JVM ainda ausentes. O fechamento de E7 depende dos relatórios individuais e da validação integrada final.

Priorizar a preparação de G-VISUAL e G-WEB no início da implementação para detectar desvios durante a construção da UI. As decisões de G-MIGRACAO e G-OBS precedem os contratos persistidos que delas dependem; mudanças necessárias para esses critérios também passam por G-JVM e G-DB conforme seu escopo.

## Registro de execução — 16/11/2026

O [incremento E1a de metadados](../reviews/frontend-parity/e1a-job-metadata/README.md) implementa
descrição e responsável da declaração até JDBC, API, busca e inspetor. Inclui expansão explícita
de schema, testes nos quatro bancos e [medições do recorte](../reviews/performance/job-metadata/README.md).
E1a permanece parcial: início efetivo e agregação da última tentativa ainda precisam de contrato
persistido que distinga aquisição de início do handler. Nenhum gate integral de E7 é fechado por
esse incremento.

## Registro de execução — 17/11/2026

O [incremento E1a/E4 de contexto de Execuções](../reviews/frontend-parity/e1a-e4-execution-context/README.md)
acrescenta runner/nó históricos na admissão, projeção limitada com vínculo entre início e tentativa,
tabela responsiva e inspetor com timeline/erro. Mantém dados legados explicitamente desconhecidos e
reconcilia conflitos/respostas perdidas de retry antes de permitir outra solicitação.

Verificação funcional: 1.311 testes Java, 36 unitários frontend e 90 cenários Chromium aprovados.
A expansão interrompida/retomada foi exercitada nos quatro bancos. A tabela do relatório detalha
P15–P18/P23/P24: naquele incremento, busca textual global, ordenação, totais consistentes e
acumulação em lotes de oito ainda estavam pendentes. E1a/E4 e os gates integrais permanecem parciais; acompanhar o
[relatório de performance](../reviews/performance/execution-context/README.md)
para a conclusão específica das operações afetadas.

As novas operações atenderam aos limites locais. A campanha preserva sinais em Jobs: H2 não
repetiu a diferença no par adicional; MySQL tem atribuição pendente; SQL Server voltou a mostrar
a cauda de cerca de 300 ms, agora com evidência JFR de espera em socket. G-JVM integral permanece
pendente. O JAR com frontend foi conferido contra API real em desktop/320 px; esse smoke não
encerra G-PACOTE/G-FLUXOS integrais.

## Registro de execução — pesquisa de Execuções, 17/11/2026

O [incremento de pesquisa e continuação](../reviews/frontend-parity/e1a-e4-execution-search/README.md)
implementa P16–P18: busca global normalizada por identidade/job/runner histórico, ASC/DESC no
servidor, totais e contador de falhas, oito linhas iniciais e acumulação de oito em oito.
Cursor identifica o conjunto e rejeita alterações com 409; a interface preserva as linhas e
solicita atualização. Mudança de filtro reinicia em oito, inclusive ao voltar a um filtro anterior.

Reactor com 1.342 testes Java aprovado antes da revisão para uma instrução SQL; os 50 testes
afetados passaram após essa revisão. Também passaram 36 unitários frontend e 61 cenários
da aplicação no navegador. Não há migração nova neste incremento.

A [campanha de performance](../reviews/performance/execution-search/README.md) preserva
baseline anterior à mudança e cobre quatro bancos, leituras isoladas e scheduler concorrente.
Os vinte conjuntos de medições terminaram: 21 violações em 480 blocos com orçamento, dezenove
nas leituras novas e duas nas referências. Contagens SQL corretas; 3.200 novas conclusões
persistidas nas oito rodadas mistas e zero FAILED. O JFR mostra esperas de socket acima de 300 ms
e custo de scan/alocação; a atribuição das caudas ainda está incompleta. Uma falha posterior do
exportador de planos foi corrigida/recuperada sem repetir latências nem mudar produção.
O JAR real foi conferido em 1440/320 px com 25 execuções, pesquisa/ordem/continuação e inspetor.
P16–P18 estão verificados funcionalmente; os limites não foram integralmente atendidos.
Isso não fecha G-JVM/G-DB nem E1a/E4 integralmente.
Histórico agregado, Capacidade e os demais critérios de E7 continuam no plano.

## Registro de execução — atribuição das caudas, 18/11/2026

O [diagnóstico por chamada](../reviews/performance/execution-residual/README.md)
concluiu nove processos nos três filtros externos remanescentes: 108 blocos e
10.800 chamadas medidas, sem violação dos orçamentos neste ensaio restrito.
As três violações da verificação completa anterior não foram reproduzidas; seus
registros permanecem válidos. Nenhum código de produção, SQL, índice ou flag mudou.

CPU/alocação concentraram-se no consumo; normalização foi frequente nas amostras
MySQL/SQL Server. A resolução de CPU observada foi 15,625 ms, e a variação entre
controles impede concluir overhead zero. A única chamada instrumentada >100 ms
teve pouca sobreposição GC, com restante não atribuído. Próximo experimento:
normalização isolada com equivalência Unicode e comparação nos quatro bancos;
isso não explica o cursor PostgreSQL. G-JVM/G-DB integrais, E1a/E4, carga mista,
capacidade e os demais critérios permanecem abertos.

## Registro de execução — normalização, 18/11/2026

A [otimização isolada de normalização](../reviews/performance/execution-normalization/README.md)
substitui a remoção de marcas por regex por varredura de pontos de código. Preserva
NFD/lowercase ROOT/strip, resultados e cursores; 169 testes funcionais passaram,
incluindo contratos JDBC nos quatro bancos e equivalência Unicode ampla.

O protocolo prévio foi cumprido sem repetição de medições: 12 leituras A→B→A e oito
cargas mistas com a mesma busca, 552 blocos/52.824 operações medidas. Alocação caiu
2,59–3,28 MiB por busca textual contra ambos os controles nos quatro bancos e em
1/4 clientes; otimização mantida. Os 360 blocos de leitura respeitaram os budgets;
nenhum gatilho de regressão predefinido foi atingido. Latência/CPU não melhoraram
uniformemente. Os 108 planos de leitura mantiveram SQL/parâmetros e estrutura resumida.

As cargas mistas concluíram 3.200 handlers (incluindo aquecimento), sem falhas, com
10.400 sucessos persistidos por rodada. JFR sem DataLoss reportado. Avisos de prelogin
e encerramento de pool foram preservados e continuam fora do escopo resolvido.
Esta campanha finita usa API programática: G-JVM/G-DB integrais, HTTP/polling/SSE
simultâneo ao scheduler, capacidade, soak, G-OBS e o aceite integral continuam abertos.
As violações históricas não foram apagadas nem declaradas corrigidas por esta mudança.

## Registro de execução — HTTP/polling/SSE concorrente, 18/11/2026

A [campanha integrada por HTTP](../reviews/performance/dashboard-http/README.md)
concluiu oito JVMs nos quatro bancos, com duas ordens de carga. Foram 16.640
requests, 12.000 novas execuções SUCCEEDED e 6.125 envelopes SSE, sem falhas
funcionais, perdas ou duplicações. Produção permaneceu idêntica; o incremento
adiciona harness, gerador externo e evidência, sem implementar histórico agregado.

O aceite de desempenho permanece parcial: três p95 de despacho H2 e um p99 de
browse PostgreSQL excederam os limites. Nenhum gatilho relativo se confirmou nas
duas réplicas; quatro aquecimentos ficaram limitados. JFR sem DataLoss reportado;
as caudas H2 coincidem com espera do loop, e as buscas PostgreSQL >500 ms com
esperas de socket. Um serviço Maven da IDE surgiu no host durante a coleta;
essa interferência possível foi registrada e não resolve a atribuição causal.

Os 24 planos foram preservados; SQL Server ba tem avisos de spill em 6h/24h.
Próximo diagnóstico deve isolar host e correlacionar tick/wake/commit e requests.
Isso não encerra G-JVM/G-DB, G-OBS, capacidade/soak, renderização no browser,
histórico agregado 6h/24h ou os demais critérios de E7. Medições adversas e
pilotos falhos permanecem disponíveis; nenhuma rodada principal foi repetida.

## Registro de execução — atribuição HTTP, 19/11/2026

O [diagnóstico H2/PostgreSQL](../reviews/performance/dashboard-attribution/README.md)
concluiu seis JVMs com controles antes/depois do tracing: 4.500 novas conclusões,
7.980 requests e zero falhas funcionais. Produção permaneceu intacta.

Foi demonstrada a supressão de wake no H2: o recibo arredondado em microssegundos
fica 100–900 ns adiante quando Clock repete o instante. Os 166 despachos medidos
>100 ms da rodada instrumentada tiveram essa condição e espera no loop; o cenário
JDBC determinístico reproduziu o mecanismo em 21 casos. Correção ainda pendente;
deve preservar elegibilidade e considerar o backoff do primeiro tick.

As três rodadas H2 excederam o p95 de despacho de 100 ms. PostgreSQL não repetiu
a cauda histórica: 540 buscas medidas <58 ms, com correlação por ID/thread/PID
validada por controle positivo. A causa daquele episódio continua aberta.
JFR sem DataLoss reportado, quatro aquecimentos limitados e seis restrições de
cadência RSS preservados; o host compartilha serviços Windows. Os 18 planos
mantêm SQL idêntico entre modos. Não houve repetição seletiva nem mudança de
heap/GC/pool/poll. Este resultado não encerra G-JVM/G-DB/G-OBS, paridade integral,
soak/capacidade, histórico agregado ou os demais critérios de E7.

## Registro de execução — correção do wake imediato, 19/11/2026

A [correção isolada do wake](../reviews/performance/immediate-wake/README.md)
compara o instante solicitado antes do arredondamento e faz uma tentativa no piso
de polling após um wake explícito cujo primeiro tick não encontrou trabalho.
Elegibilidade persistida, commit, rollback e deduplicação continuam respeitados.
Alteração restrita a dois arquivos de produção; 12 falhas reproduzidas antes e
1.378 testes/141 suítes aprovados depois, incluindo os quatro bancos JDBC.

A comparação fixa de 16 JVMs concluiu 12.000 execuções, 21.280 requests e 12.255
envelopes SSE sem falhas funcionais. H2 despacho p95 caiu de 196,5 para
28,0–28,1 ms. Todas as oito candidatas atenderam aos limites absolutos; as três
violações são dos controles. O custo H2 permanece aberto: **21,5–21,6% mais
statements JDBC**, acima do gatilho registrado nas duas candidatas, com aumento
principal nas consultas de candidatos por shard. Cinco alertas relativos de
polling com poucas amostras também estão preservados. Não houve mudança de SQL,
índices, schema, heap, GC, pool ou polling para obter esse resultado.

Dez aquecimentos ficaram limitados por compilação. Um reinício do controlador
interrompeu a coleta final host/RSS de PostgreSQL candidate-2; o teste e os dados
de carga/JFR concluíram, mas o exit code Maven é desconhecido. As demais quinze
saídas Maven foram zero. Ordem preservada, nenhuma rodada repetida. JFR sem
DataLoss e 144 planos com SQL idêntico entre tratamentos; ausência de spills e da
cauda PostgreSQL histórica neste ensaio não resolve os episódios anteriores.

Relatório, evidências e hashes conferidos; processos de teste/build e containers
encerrados, preview desligado. Próximo incremento: reduzir ou justificar o custo
adicional de sondagem H2 com novo protocolo, preservando as regressões de wake e
elegibilidade e melhorando a estabilidade/telemetria da medição. G-JVM/G-DB
integrais, G-OBS, capacidade/soak, browser real, histórico agregado e os demais
critérios de E1a/E4/E7 permanecem abertos.

## Registro de execução — navegador real, 22/11/2026

Primeira [baseline G-WEB com JAR/backend reais](../reviews/performance/browser-runtime/README.md)
concluída, com protocolo, coletores, fontes e artefatos preservados. Produção e
referência visual não mudaram. Seis browsers D1/M1/M2/D2/D3/M3 exercitaram
24 carregamentos e 150 ações sobre 512 execuções SUCCEEDED, incluindo busca,
ordenação, detalhes, 128 linhas acumuladas e as cinco rotas atuais.

G-WEB permanece **parcial**: 15 violações dos limites registrados, repetidas nas
três rodadas do perfil restrito (390 px, CPU 4×, 150 ms e 1,6 Mbit/s). Execuções
frias prontas em 6,216–6,261 s; Visão geral em 7,215–7,259 s. As duas telas
excederam LCP de 2,5 s, e a primeira navegação à Visão geral passou de 1 s.
Desktop, buscas e paginação atenderam aos limites desta baseline. Isso não é
comparação antes/depois nem medição de experiência de campo.

Ensaio separado: outras 512 conclusões, 20 ciclos em cinco minutos e 330 s de
repouso, 214 ações. Heap retido 10,968 → 14,907 MiB; residual +3,939 MiB dentro
do orçamento max(20%, 5 MiB), sem causa atribuída. DOM/documentos/stream estáveis.
Não equivale a ausência de vazamento, soak prolongado ou prova de liberação no
servidor. Host compartilhado e instrumentação sem overhead calibrado limitam
as conclusões; todos os valores e um pico transitório foram preservados.

36 testes frontend e quatro controles unitários passaram; controle positivo e
piloto de navegador aprovados após correção do harness, com a tentativa anterior
mantida. Package Maven passou com testes Java pulados. Os 69 arquivos atuais do
frontend conferem com o JAR; 117 assets excedentes no pacote seguem pendentes
em G-PACOTE. Custom mounts/segurança, histórias maiores/mistas, comparação futura
e demais critérios integrais não foram fechados. Os alertas de servidor e a
lacuna ETW continuam separados; consultar CONTINUAR.md para a retomada completa.

## Registro de execução — contraste CPU/rede do navegador, 22/11/2026

O [contraste registrado](../reviews/performance/browser-factorial/README.md)
concluiu 16 browsers em quatro condições, todas 390×844, com o JAR da baseline
inalterado. Ordem Williams fixa, 64 carregamentos e 400 ações, 2.198 requests e
1.191 mensagens SSE sobre 512 execuções SUCCEEDED. Busca, detalhes, ordenação,
128 IDs acumulados e rotas passaram; nenhum erro funcional/coletor reportado.

Rede isolada reproduziu 95,6–95,9% do excesso de tempo frio em Execuções e
94,8–96,8% em Visão geral frente à condição sem restrições. A previsão registrada
foi satisfeita nos quatro blocos de cada página. As parcelas não são aditivas;
fase de SSE, backend compartilhado e host permanecem limitações. **40 alertas**
preservados, cinco em cada uma das oito rodadas com rede limitada. Rodadas sem
limitação de rede passaram nos mesmos budgets. G-WEB continua parcial.

Os mesmos JS/fontes foram transferidos em todas as condições, sem Content-Encoding.
Sizing offline com gzip no JS indica cerca de 63% menos bytes de corpo; não foi
implementado nem medido como candidata no navegador. Próximo incremento: registrar
comparação isolada de assets públicos pré-comprimidos, com fallback/cache/mounts
e gates aplicáveis, mantendo controle congelado e limites originais.

Sete testes unitários e 120 verificações passaram; 393 inputs de produção e o JAR
não mudaram. 236 artefatos brutos indexados, 104 evidências publicadas e verificadas;
180 arquivos brutos/83 publicados anteriores preservados por hash. Nenhum rebuild
ou nova suíte Java. Processos próprios encerrados, prévia desligada. Residual de
heap, 117 assets excedentes, custom mounts/segurança, E1b/E1c/E5/E6, os demais gates
integrais e os impedimentos históricos de backend/ETW/host continuam abertos.

## Registro de execução — assets pré-comprimidos, 22/11/2026

A [comparação registrada](../reviews/performance/asset-compression/README.md)
implementou gzip no build dos JS/CSS com hash e negociação no resource handler,
com fallback identity, Vary/304, segurança/CSRF e mounts verificados. Quatro
inputs de produção mudaram; todos os bytes originais da UI foram preservados.
Não houve mudança de SQL, schema, scheduler, heap/GC ou referência visual.

Seis JVMs em ordem fixa A1/B1/B2/A2/A3/B3 concluíram 48 carregamentos, 300 ações,
1.653 requests de navegador e 855 mensagens SSE. Cada rodada confirmou 512
execuções iniciais e 40 adicionais SUCCEEDED. Sem falha funcional ou perda
reportada. A candidata reduziu readiness frio em 51,45–51,67% para Execuções
e 51,55–52,16% para Visão geral; JS/fontes transferidos caíram cerca de 63%.
Previsão satisfeita nos três pares de ambas as páginas.

**G-WEB permanece parcial:** readiness/LCP frios passaram, mas as três
navegações iniciais à Visão geral levaram 1,118–1,159 s contra 1 s. Quinze
alertas dos controles preservados. Desktop e demais budgets passaram. A fase
de SSE e a pequena margem de LCP de Execuções limitam extrapolações.

Probe simultâneo de assets/API, dashboard/SSE e submissões completou 9.000
requests, incluindo 6.000 medidos, sem exceder limites absolutos ou relativos.
Alocação ponderada JFR subiu 8,35–9,69%, abaixo do gatilho registrado; CPU por
request caiu nos três pares. Sem DataLoss; cinco janelas tiveram compilação
>100 ms. Nenhum ajuste de JVM foi justificado nesse cenário, mas warmup limitado,
host compartilhado e overhead não calibrado mantêm G-JVM integral aberto.

183 testes Java/16 suítes, 37 frontend, nove do coletor e 194 verificações
passaram. 533 artefatos brutos indexados e 275 evidências publicadas conferidas;
416 brutos/187 publicados anteriores intactos. 186 arquivos frontend originais
preservados, 22 gzip válidos e 91 arquivos do dist conferidos com a candidata.
Os 117 assets excedentes seguem pendentes em G-PACOTE. Pilotos/empacotamentos
rejeitados e falha de exportação JFR estão documentados; nenhuma rodada
principal foi repetida. Processos próprios encerrados, prévia desligada.

Próximo passo: diagnosticar a navegação residual à Visão geral com o limite
original. Esta evidência cobre o serving de assets e os fluxos documentados;
não encerra G-PACOTE/G-VISUAL integrais, o residual de heap, E1b/E1c/E5/E6,
os alertas históricos de backend ou as lacunas ETW/host/overhead.

## Registro de execução — imports paralelos da Visão geral, 22/11/2026

A [comparação registrada](../reviews/performance/overview-route/README.md)
inicia página e gráfico em paralelo ao carregar a rota, preservando a exibição
independente dos cards. Um teste de falha encontrou também um defeito anterior
na recuperação da navegação; a emenda pré-coleta incluiu o reset da fronteira
de erro quando a rota renderizada muda. Dois inputs de produção alterados,
395 conferidos; nenhum byte Java fora do JAR da UI mudou.

Seis JVMs A1/B1/B2/A2/A3/B3 concluíram 48 carregamentos, 300 ações, 1.684 requests
e 855 mensagens SSE sobre 3.072 fixtures SUCCEEDED, sem falha funcional ou perda
reportada. Navegação restrita caiu de 1,126–1,143 para 0,951–0,957 s: ganhos de
170,3–191,6 ms e previsão cumprida em 3/3 pares. Gap dos downloads caiu de
194,6–206,8 para 0,8–1,0 ms. Zero alerta absoluto na candidata, três nos controles.

**G-WEB continua parcial:** houve um alerta relativo de readiness frio desktop,
1.782,8 → 2.086,2 ms, aumento de 17,02%. A segunda leitura SSE chegou 306,7 ms
mais tarde, associação que não elimina o alerta. Reload restrito de Visão geral
também piorou dentro do limite absoluto. Margem da navegação é só 42,7–49,2 ms;
não equivale a SLO de campo. Próximo passo: investigar fase de SSE com offsets
de entrada registrados antes de outra alteração de UI.

59 testes de navegador, 49 Node e 198 verificações passaram; falhas iniciais
preservadas. Package aprovado com testes Java pulados; os 183 testes anteriores
valem apenas para o escopo Java inalterado. 519 artefatos brutos e 340 publicados
conferidos; 949 brutos/462 publicados históricos intactos. 93 arquivos do dist
conferem e 35 gzip decodificam exatamente. Pacote tem 141 extras (117 históricos
+ 24 substituídos), mantidos para G-PACOTE. Piloto customizado aprovado, nenhuma
rodada principal repetida, processos próprios encerrados e prévia desligada.
Sem novo resultado G-JVM, commit, push ou deploy. Residual de heap, paridade
integral, E1b/E1c/E5/E6 e lacunas históricas de backend/ETW/host permanecem abertos.

## Registro de execução — atividade histórica, 02/12/2026

E1b passou a fornecer 24 intervalos e totais de conclusão para 1h/6h/24h,
com cobertura persistida por instalação e limpeza. O painel consulta o histórico
pela API e preserva a seleção. O [relatório](../reviews/performance/activity-history/README.md)
registra as quatro bases, planos, ensaios e verificação do JAR. A comparação
com scheduler e retenção concorrentes, a composição visual completa de E5 e
os critérios integrados de paridade seguem pendentes.
