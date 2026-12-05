# Nova direção visual do frontend — novembro de 2026

Implementação de 15/11/2026, a partir do protótipo solicitado. Esta versão sucede a etapa em grafite descrita em `frontend-polish-2026-11.md`.

## Direção aplicada

O painel operacional passou a usar fundo cinza claro, superfícies brancas, texto grafite e azul cobalto para ações. A tipografia Geist organiza títulos, métricas e conteúdo; JetBrains Mono continua reservada aos identificadores e dados técnicos. As fontes são locais, sem dependência de CDN em tempo de execução.

- Navegação lateral mais leve, marca compacta e indicação clara da página ativa.
- Métricas com números maiores e divisórias discretas, reduzindo molduras repetidas.
- Atividade e atenção agrupadas em uma superfície, com divisão responsiva e duas escalas preservadas no gráfico real.
- Listagens com filtros mais simples, cabeçalho opaco, coluna de identificação fixa em desktop e seleção azul suave.
- Detalhes em painel branco, campos empilhados no celular e alinhados em duas colunas em telas maiores.
- Capacidade em linhas e políticas de limite sem cartões aninhados.
- Estados com rótulos explícitos e cores ajustadas para fundos claros; foco de teclado e preferência por movimento reduzido preservados.

O frontend real mantém suas consultas, filtros na URL, atualizações SSE, distinção entre nó e cluster, paginação, CSRF e idempotência. Não foram alterados contratos de API nesta etapa visual.

## Protótipo independente

`mohs-ui/frontend/prototype/index.html` oferece uma versão demonstrativa em português com navegação, filtros, detalhes e simulação de ações. Usa somente dados locais de demonstração; não executa operações no backend. Seu CSS e seu build são separados do aplicativo real. O gráfico é carregado em módulo próprio.

- Aplicativo local: `http://127.0.0.1:5173/mohs-ui/`
- Protótipo local: `http://127.0.0.1:5173/prototype/`
- Build separado: `npm run prototype:build` em `mohs-ui/frontend`.

## Verificação

- Build de produção com TypeScript e Vite concluído.
- 11 testes existentes do frontend passaram, incluindo filtros, atualização ao vivo, CSRF e idempotência.
- Build separado do protótipo concluído sem o aviso de chunk acima de 500 kB.
- Diferenças verificadas com `git diff --check`.

## Inspeção visual concluída

A versão clara foi inspecionada no Microsoft Edge em desktop e com emulação responsiva de 320 e 390 px. Foram confirmados:

- Overview em desktop: hierarquia, métricas, gráfico, alertas e indicação do período selecionado.
- Sidebar expandida e recolhida, com alinhamento dos ícones; menu móvel com navegação para outra página.
- Jobs: busca por `weekday`, resultado de 1 entre 27 jobs, filtros ativos e abertura/fechamento dos detalhes.
- Rate limits: apresentação das políticas, abertura dos campos de ajuste e cancelamento sem enviar alterações.
- Runners: métricas e linhas de capacidade em desktop e em 320 px.
- Executions em 320 px: filtros, sete colunas do calendário, pausa/retomada da lista e abertura/fechamento dos detalhes de uma execução.
- Overview em 390 px: métricas em duas colunas, gráfico e alertas empilhados.
- Busca global aberta pelo atalho `Ctrl+K`.
- Protótipo: carregamento da visão geral e do gráfico em desktop.

Não foram observados cortes de conteúdo nos componentes inspecionados. As tabelas mantêm rolagem horizontal própria em telas estreitas. Ao terminar, a emulação e o DevTools foram fechados, a lista voltou a receber atualizações e o painel principal ficou aberto na visão geral.

A revisão independente de código também confirmou os ajustes de contraste dos campos, seleção/foco do período e alinhamento da sidebar recolhida. A verificação móvel utilizou emulação, sem dispositivo físico; esta etapa não representa uma auditoria completa de acessibilidade nem teste das operações de alteração de dados. As alterações permanecem locais, sem commit ou push.
