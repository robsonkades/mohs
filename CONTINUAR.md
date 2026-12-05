# Retomada — Mohs

## Painel e documentação — 04/12/2026

O README e o guia de operação mostram a interface do JAR da demonstração com dados de H2.
As quatro capturas cobrem o histórico de uma hora, o gráfico ao vivo do Diagnóstico operacional,
a lista de jobs filtrada e a linha do tempo de uma execução. A revisão do PR #44 passou por
1.458 testes Java, 41 testes unitários da interface, 15 do coletor e 172 testes no Chromium.
As anotações abaixo registram medições e prévias anteriores.
[Guia do painel](docs/13-operations/dashboard.md) · [Execução local](docs/14-development/local-development.md)

## Entrega local validada — 04/12/2026

O Maven concluiu os 12 módulos e os 1.418 testes Java passaram. O frontend foi compilado separadamente. Passaram 38 testes unitários da interface, 13 do coletor e 171 no Chromium. Nenhum teste foi pulado. Os 124 arquivos do frontend conferem com os do JAR e o SHA-256 do JAR gerado é idêntico ao da prévia na porta 8085. Resultados por módulo e pacote (arquivo local `docs/reviews/performance/trace-factorial/release-verification.json`) · [Prévia local](http://127.0.0.1:8085/mohs-ui/).

## Agendamento simultâneo no JAR corrigido — 04/12/2026

Os modos imediato, por atraso e por horário absoluto passaram em H2, PostgreSQL, MySQL e SQL Server. Em cada cenário, cinco pedidos paralelos com a mesma chave e um reenvio após a conclusão produziram uma execução. Os 72 pedidos válidos geraram 12 execuções, todas concluídas na primeira tentativa. O painel móvel mostrou a transição do agendamento por horário nos quatro bancos. [Prévia local](http://127.0.0.1:8085/mohs-ui/) · Relatório (arquivo local `docs/reviews/performance/trace-factorial/README.md#agendamentos-simultâneos-com-a-mesma-chave`).

## Prévia local do agendamento corrigido — 04/12/2026

O JAR corrigido está em execução na porta 8085 com H2 em memória. O fluxo do botão Executar job até os detalhes da execução passou no Chromium a 1440 e 390 px. No teste móvel, o servidor aceitou o primeiro pedido e o navegador simulou a perda da resposta. O reenvio pela interface devolveu o mesmo ID e o mesmo `Location`, e o histórico ganhou uma única execução. Os dois jobs de demonstração concluíram. No Diagnóstico operacional, as medidas do gráfico e dos cartões permaneceram estáveis em 36 atualizações ao vivo nas larguras de 320, 390 e 1440 px. [Abrir prévia corrigida](http://127.0.0.1:8085/mohs-ui/) · Verificação dos agendamentos (arquivo local `target/submit-lookup-01/preview-flow.json`) · Medidas do layout (arquivo local `target/submit-lookup-01/live-layout.json`).

## P95 após a retirada de uma leitura no agendamento — 04/12/2026

Em quatro pares de JVMs com PostgreSQL, o p95 de submissão diminuiu em três. A variação estimada foi −5,5%, com intervalo de 90% de −23,0% a +16,1%. As oito rodadas confirmaram uma leitura a menos por submissão na versão corrigida. Foram 1.200 submissões medidas e 1.800 jobs concluídos na primeira tentativa incluindo o aquecimento. Método e resultados (arquivo local `docs/reviews/performance/trace-factorial/README.md#comparação-do-p95-após-a-retirada-da-leitura`).

## Uma leitura a menos ao agendar um job pela API — 04/12/2026

O controlador REST passou a confirmar a existência em separado somente quando a busca pela referência executável falha. No PostgreSQL, cada uma das 150 submissões medidas fez oito chamadas SQL frente às nove das gravações anteriores. Os 225 jobs concluíram na primeira tentativa. O JAR passou na verificação de idempotência com H2 e a prévia na porta 8084 segue com o pacote anterior. Análise e validação (arquivo local `docs/reviews/performance/trace-factorial/README.md#consultas-sql-na-submissão`) · JAR verificado (arquivo local `target/submit-lookup-01/candidate.jar`).

## Recorrência da espera antes do filtro HTTP — 04/12/2026

Em uma nova JVM com PostgreSQL e rastreamento local, nenhuma das 150 submissões medidas atingiu os 7,1532 ms anteriores. O máximo foi 3,0039 ms e o p95 foi 0,4506 ms. A análise complementar do escalonamento encontrou pelo menos 2,778 ms com a thread pronta e fora da CPU no pedido do máximo. Quatro dos seis controles permitiram alinhar os relógios. Resultados e limites (arquivo local `docs/reviews/performance/trace-factorial/dispatch-recurrence.json`).

## Submissões mais lentas nas gravações locais de PostgreSQL — 04/12/2026

Das 1.200 submissões correlacionadas após aquecimento, a análise acompanhou as oito mais lentas em cada uma das oito JVMs instrumentadas. O filtro HTTP concentrou mais da metade da duração em 62 de 64 pedidos. Nos outros dois, houve uma espera após a saída do servidor com 5,74 ms da thread do cliente fora da CPU, e uma espera de 7,15 ms no servidor antes do filtro. A análise descreve as gravações novas, com os 19 alertas históricos ainda sem atribuição causal. Relatório e requisições (arquivo local `docs/reviews/performance/trace-factorial/README.md#onde-as-submissões-mais-lentas-passaram-tempo`).

## Conclusão da medição de Jobs no desktop — 04/12/2026

O teste consultava o título acessível durante a troca de tela e interferia no tempo de renderização. Com a consulta após a medição, o JAR atual da porta 8084 abriu Jobs em 62,9–63,3 ms no desktop e 394,7–460,8 ms no perfil móvel. Os limites eram 500 e 1000 ms. Os 24 carregamentos e as 150 interações da versão atual atenderam aos orçamentos. Passaram também os 13 testes do coletor. [Prévia atual](http://127.0.0.1:8084/mohs-ui/) · Comparação dos dois pacotes e limitações (arquivo local `docs/reviews/performance/jobs-navigation/desktop.md`).

## Navegação móvel de Execuções para Jobs — 04/12/2026

O título principal e o estilo da página agora acompanham a tabela exibida durante o carregamento de outra rota. A matriz final com o JAR da porta 8084 registrou 691,1, 856,5 e 857,7 ms para abrir Jobs no perfil móvel após acumular 128 execuções. O limite é de 1000 ms. Os 24 carregamentos e as 150 interações ficaram dentro dos orçamentos. No desktop, o mesmo percurso levou 145,9–163,0 ms, acima da medição anterior e dentro do limite de 500 ms. [Prévia atual](http://127.0.0.1:8084/mohs-ui/) · Comparação, limitações e resultados (arquivo local `docs/reviews/performance/jobs-navigation/README.md`).

## Horário de próximos disparos e medição do pacote final — 04/12/2026

A prévia atual roda na porta 8083. A posição do relógio em “Próximos disparos” variava até 46,84 px no desktop. Com o início do horário fixo na coluna, o navegador registrou zero deslocamentos em 36 atualizações reais distribuídas entre 320, 390 e 1440 px. Passaram os 170 cenários Chromium, os 38 testes unitários do frontend e os 16 testes Java selecionados. [Abrir prévia](http://127.0.0.1:8083/mohs-ui/) · JAR (arquivo local `target/diagnostics-clock/candidate.jar`).

Os 24 carregamentos e 149 das 150 interações atenderam aos orçamentos. Na terceira rodada móvel, a navegação do histórico com 128 linhas para Jobs levou 1057 ms frente ao limite de 1000 ms. O mesmo percurso registrou 1057,5 ms na versão anterior. O alerta segue aberto e os registros preservam as duas rodadas. Nas seis aberturas frias móveis adicionais, o maior LCP foi 2392 ms. Resultados e investigação da rota Jobs (arquivo local `docs/reviews/frontend-parity/diagnostics-refresh/runtime.md`).

## Diagnóstico operacional e calibração final do rastreamento — 04/12/2026

O usuário aceitou a correção do Diagnóstico operacional. A revisão técnica de Jobs, Execuções e Capacidade foi concluída em seis larguras. As 18 verificações na prévia com H2 passaram, incluindo atualização manual, abertura e fechamento dos detalhes e navegação para o diagnóstico de runners. Revisão visual e resultados (arquivo local `docs/reviews/frontend-parity/diagnostics-refresh/README.md`).

O gráfico de atividade mantinha menos espaço para a legenda enquanto as filas estavam vazias. Ao chegar trabalho, seu traçado se deslocava até 92 px no celular. Os cartões também mudavam de largura no desktop e de altura ao atualizar horários no celular. A correção manteve a geometria em seis larguras de 320 a 1920 px. O fluxo real e a atualização manual passaram na prévia local com H2. [Abrir a versão corrigida](http://127.0.0.1:8082/mohs-ui/) · Relatório e medidas (arquivo local `docs/reviews/frontend-parity/diagnostics-refresh/README.md`) · JAR (arquivo local `target/diagnostics-refresh/candidate.jar`).

A calibração completou 16 JVMs com PostgreSQL, 6.416 requisições válidas e 3.600 execuções bem-sucedidas. A variação estimada do p95 de submissão com rastreamento completo foi de −5,42%, com intervalo de 90% de −22,64% a +15,64%. A campanha encerrou no tamanho registrado. A decisão local é medir latências de referência com os coletores opcionais desligados e usar o rastreamento completo para diagnóstico por requisição. Os registros dos 19 alertas antigos são insuficientes para atribuir suas causas. Resultados e protocolo (arquivo local `docs/reviews/performance/trace-factorial/README.md`).

## Captura ETW e calibração PostgreSQL concluídas — 04/12/2026

O WPR funcionou neste computador ao executar a coleta com o privilégio de perfil. As duas gravações sob carga tiveram zero eventos e zero buffers perdidos. Os quatro blocos concluíram 900 jobs e 1.604 requisições válidas. O p95 de submissão variou −11,41% e −5,37% com o rastreamento ligado em relação ao controle pareado. O primeiro par saiu da faixa de ±10% definida antes da coleta. A captura local permite investigar requisições novas. A variação entre as rodadas ainda impede uma conclusão de equivalência de desempenho ou de causalidade para os 19 alertas antigos. Resultados da calibração e do escalonamento (arquivo local `docs/reviews/performance/local-scheduling/README.md`).

No lote B1 de 30 s, quatro consultas levaram 28,61–29,74 ms no cliente. Após a saída da válvula Tomcat, a thread principal do Node permaneceu 20,10–22,49 ms fora da CPU após trocas em estado `Ready`. No lote correspondente de B2, a janela inteira entre a saída da válvula e o callback ficou entre 1,29 e 3,93 ms. Correlação por pedido e thread (arquivo local `docs/reviews/performance/local-scheduling/scheduling.json`).

## Gráfico alinhado e validado em 320 e 390 px — 04/12/2026

O início do gráfico da Visão geral ficou a 0,55 px da referência em 320 px e a 0,73 px em 390 px. Nas 18 aberturas frias dessas duas larguras, o LCP ficou entre 2.208 e 2.452 ms. O aviso de cobertura parcial, os alvos de 44 × 44 px e a navegação por teclado passaram. A matriz completou 150 interações, e passaram 166 cenários Chromium. A [prévia deste JAR](http://127.0.0.1:8081/mohs-ui/) usa H2 em memória. A porta 8080 conserva a prévia anterior. Relatório e capturas (arquivo local `docs/reviews/frontend-parity/overview-chart-alignment/README.md`) · JAR verificado (arquivo local `target/chart-alignment/candidate.jar`).

Na sessão sem elevação, o WPR recusou a captura ETW. A coleta elevada posterior está registrada acima. O alinhamento do gráfico encerra a pendência geométrica móvel. O aceite visual integral das quatro telas segue aberto.

## Visão geral e investigação de latência — 04/12/2026

O carregamento sob demanda dos subconjuntos de fonte reduziu a folha CSS comprimida de 57.465 para 25.048 bytes no ensaio isolado. Nas duas JVMs de cada versão, o LCP móvel da Visão geral ficou entre 2.444 e 2.612 ms no controle e entre 2.300 e 2.368 ms com a alteração. As 54 referências de fonte mantiveram o mesmo conteúdo. O JAR com a legenda e os botões de período de 44 × 44 px (arquivo local `target/overview-delivery/release.jar`) tem SHA-256 `8f2d6d7ba4a2b90ef08dca1951514ecf23c44df07e707bf2970257e138f76303`. O build conferiu 124 arquivos web, e passaram 166 cenários Chromium, 38 testes de frontend e 16 testes Java selecionados. Relatório (arquivo local `docs/reviews/frontend-parity/overview-delivery/README.md`).

A revisão dos 19 alertas (arquivo local `docs/reviews/performance/polling-peaks/README.md`) localizou os 15 máximos de polling em seis lotes e relacionou as pilhas JDBC aos respectivos controladores. A investigação de causa segue limitada pela ausência das marcas nas requisições originais. O WPR recusou uma nova captura em 04/12 com `0xc5585011`.

O LCP da Visão geral ficou entre 2.132 e 2.372 ms nas 12 aberturas frias do JAR final no perfil móvel. A matriz de 24 cargas e 150 interações ficou dentro dos orçamentos, com CLS máximo de 0,044. Nos 20 ciclos seguidos de 330 s de estabilização, o heap retido cresceu 3,23 MiB e permaneceu dentro da margem de 5 MiB. Medidas do JAR e dos controles (arquivo local `docs/reviews/frontend-parity/overview-delivery/measurements.json`).

A [prévia local](http://127.0.0.1:8080/mohs-ui/) usa o JAR acima com H2 em memória. O health retornou `UP`, e o painel, a API de jobs e o JavaScript retornaram HTTP 200. O hash do JavaScript servido coincide com o inventário do JAR. Na comparação com o protótipo, o gráfico ainda começa 40,0 px mais abaixo em 320 px e 43,7 px em 390 px. O aceite visual integral continua aberto. Galeria das quatro telas em seis larguras (arquivo local `target/overview-delivery/release-visual/index.html`).

A suíte Java do aplicativo e de suas dependências completou 1.413 testes aprovados. A primeira rodada encontrou uma recusa de conexão com o Ryuk no último módulo. Os dois testes desse módulo passaram ao usar a porta publicada no loopback. Os três testes adicionais do rastreamento HTTP também passaram. Resultados Java (arquivo local `docs/reviews/frontend-parity/overview-delivery/java-tests.json`).

## Oito execuções no histórico de desktop — 03/12/2026

O histórico de Execuções (arquivo local `docs/reviews/frontend-parity/executions-desktop-density/README.md`) passou de seis para oito linhas completas em 1.024 × 900 e 1.440 × 900 px. A primeira começa 40 px mais acima nas duas larguras. A oitava termina a 880 e 876 px, respectivamente. As capturas de 320, 390 e 768 px coincidem com as anteriores. O teste de regressão compara a quantidade de linhas com a referência nas seis larguras.

O JAR local verificado (arquivo local `target/execution-desktop/candidate.jar`) tem SHA-256 `38e808a10275cc3713cdcad5f9bcf4d504fd2c5796b5d42a40aa4a628c7378cd`. A verificação em H2 abriu por teclado a oitava execução nas duas larguras. A instância da porta 8080 continua com o pacote iniciado antes das correções de Capacidade e do histórico de desktop.

O LCP móvel da Visão geral continua em aberto. No último ensaio do indicador de ocupação (arquivo local `docs/reviews/frontend-parity/overview-occupancy/verification.json`), uma das três aberturas frias excedeu 2.500 ms. A próxima verificação de desempenho pode reproduzir essa entrada direta em 390 × 844 px e identificar o elemento de LCP e o intervalo que varia entre as amostras. A atribuição dos alertas históricos de backend também segue aberta.

## Nome e estado do nó em Capacidade — 03/12/2026

O cartão do nó em Capacidade (arquivo local `docs/reviews/frontend-parity/capacity-node-mobile/README.md`) exibe `test-worker-01` em uma linha a 320 × 740 px, com horário e fuso legíveis e o estado abaixo. “Distribuição de trabalho” começa a 590,8 px, contra 590,7 px no protótipo. A verificação inclui um identificador de 96 caracteres, um nome com separadores e a ausência de identidade. As capturas entre 768 e 1.920 px coincidem com as anteriores.

O JAR local verificado (arquivo local `target/capacity-node/candidate.jar`) tem SHA-256 `115fbbcb35f2d303fde5508b287842df7cf9ae0c73322affd59bce799ee1d4d1`. A comparação atualizada das quatro telas em seis larguras (arquivo local `target/capacity-node/visual/index.html`) inclui 24 pares e suas diferenças. O servidor iniciado antes desta revisão na porta 8080 usa o pacote de Visão geral.

Para continuar a revisão visual, medir por que o histórico de Execuções mostra seis linhas completas em 1.024 × 900 e 1.440 × 900 px, frente a oito na referência. Os registros da tabela (arquivo local `docs/reviews/frontend-parity/executions-mobile-density/README.md`) contêm as contagens e posições iniciais. O LCP móvel da Visão geral e a atribuição dos alertas históricos do backend seguem abertos.

## Ocupação do nó em uma linha na Visão geral — 03/12/2026

A comparação da ocupação e do gráfico (arquivo local `docs/reviews/frontend-parity/overview-occupancy/README.md`) confirma a leitura de 18 de 106 em uma linha nas seis larguras. O gráfico começa 39 px mais acima em 320 × 740 px e 40 px mais acima em 768 × 1.024 px. Nas outras quatro larguras, começa na mesma posição. O indicador também comporta valores de dez dígitos em até duas linhas, com acesso à página Capacidade por teclado.

O JAR local verificado (arquivo local `target/overview-occupancy/candidate.jar`) tem SHA-256 `75e7a13ee45500da1c044c4d22fa5f7feba2dc3994e88905d7d3643296549793`. Uma das três aberturas frias da Visão geral a 390 px excedeu a meta de LCP, com 2.536 ms. Amostras do pacote (arquivo local `docs/reviews/frontend-parity/overview-occupancy/verification.json`).

A próxima diferença visual registrada está em Capacidade a 320 px. A revisão das seis larguras (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) observou a quebra do nome do nó ao lado do estado. Reproduzir com a mesma fixture e com um identificador longo, e verificar a legibilidade do nome completo, do estado e do horário da leitura. O LCP móvel da Visão geral e a atribuição dos alertas históricos do backend continuam em aberto.

## Quatro jobs completos no viewport de 320 px — 03/12/2026

A lista móvel de Jobs (arquivo local `docs/reviews/frontend-parity/jobs-mobile-density/README.md`) mostra quatro linhas completas a 320 × 740 px e seis a 390 × 844 px, como na referência. Antes, cabiam três e cinco. A chave completa quebra dentro da célula. Os testes verificam nomes e chaves longos, ícones de estado, opções por teclado e retorno do foco à ação de linha após cancelar. As capturas entre 768 e 1.920 px coincidem com as anteriores.

O JAR local verificado (arquivo local `target/jobs-density/candidate.jar`) tem SHA-256 `4ff4befee29d15be139e7a1fe5720d3644a5f54c5045e3c988180602d35ee0c9`. A lista do demo trouxe 27 jobs com H2 em `/tenant`, e o navegador confirmou quatro linhas completas a 320 px.

A próxima pendência visual registrada é o indicador de ocupação da Visão geral. Na comparação das seis larguras (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`), o denominador 106 quebrou a linha em 320 e 768 px e deslocou o gráfico. Comparar ambas as larguras com a mesma fixture e conferir o espaço do gráfico e a leitura de valores maiores. O LCP móvel da Visão geral e a atribuição dos alertas históricos do backend continuam em aberto.

## Quatro execuções completas no viewport de 320 px — 03/12/2026

A correção de densidade da lista de Execuções (arquivo local `docs/reviews/frontend-parity/executions-mobile-density/README.md`) foi aplicada ao frontend do produto. Em 320 × 740 px, a primeira linha começa em 469 px e a quarta termina em 729 px. Antes, uma única linha aparecia parcialmente. Em 390 × 844 px cabem cinco linhas completas, frente a três antes. As quatro capturas entre 768 e 1.920 px coincidem com as da aplicação anterior. O teste cobre filtros, ordenação e opções por teclado. O aceite é específico da lista móvel de Execuções.

O novo JAR candidato local (arquivo local `target/execution-density/candidate.jar`) tem SHA-256 `a4510ac493fa2b3fe39880caa5f9f0b2cfbecf2e4fe70fc170d4c35e3950667b`. A verificação a 320 px passou com H2 e contexto `/tenant`. A 390 px, reservar espaço para as linhas durante a primeira consulta reduziu o CLS observado de 0,132 para menos de 0,001. Nas três aberturas frias, o LCP de Execuções ficou entre 2.300 e 2.308 ms. A Visão geral excedeu 2.500 ms nas três aberturas. Medições dos pacotes (arquivo local `docs/reviews/frontend-parity/executions-mobile-density/verification.json`).

No G-VISUAL, a revisão de Jobs (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) também registrou perda de linhas a 320 px. A próxima comparação pode medir os controles acima da tabela de Jobs com a fixture existente, conferindo nomes longos, chaves e acesso às ações. A Visão geral móvel e a atribuição dos alertas históricos de backend continuam abertas.

## Montagem das contagens por intervalo avaliada — 03/12/2026

O experimento com a tabela recolhida (arquivo local `docs/reviews/performance/overview-interval-rows/README.md`) terminou com 24 aberturas frias em oito JVMs. Os dois pacotes usaram a consulta antecipada da rodada anterior. Montar as 24 linhas ao expandir aumentou o tempo de abertura por teclado em todos os 12 pares. O ganho mediano de LCP mudou de +12 para −8 ms com cobertura parcial e de +24 para −16 ms com cobertura completa. Teclado, horários e contagens passaram nas verificações. A alteração ficou na cópia experimental e o JAR de produto continua sendo o da entrada direta de Execuções.

A pendência visual prioritária é a densidade de Execuções a 320 px. A revisão visual (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) registrou uma execução visível antes da rolagem, frente a quatro na referência. Reproduzir o viewport com os mesmos dados, medir o espaço de filtros e controles acima da tabela e verificar o acesso por teclado ao experimentar uma disposição mais compacta. G-WEB da Visão geral e a atribuição dos alertas históricos de backend continuam abertos.

## Consulta antecipada da Visão geral testada — 03/12/2026

O ensaio com cobertura parcial e completa (arquivo local `docs/reviews/performance/overview-activity-prefetch/README.md`) terminou com 24 aberturas móveis e 8 JVMs. O JAR experimental revisado fez um GET por abertura para 1, 6 ou 24 h. Com cobertura parcial, os ganhos medianos de LCP foram de 120 e 184 ms. Com cobertura completa, o título atrasou 60 e 12 ms. Na primeira réplica completa, as cinco linhas recentes atrasaram 48,6 ms e a tela pronta atrasou 59,7 ms. A antecipação ficou na cópia experimental. O candidato de produto continua sendo o JAR da entrada direta de Execuções.

Para continuar G-WEB, isolar o custo da primeira renderização quando a atividade já está em cache. Uma hipótese testável é montar as linhas de “Contagens por intervalo” ao expandir o controle. Repetir as duas coberturas, conferir abertura por teclado e contagens após troca de período, e medir título, aviso, lista recente e prontidão da página. Os traces deste ensaio delimitam o intervalo de avaliação da rota até a pintura.

## Visão geral medida entre a resposta de atividade e o LCP — 03/12/2026

O diagnóstico da pintura do aviso (arquivo local `docs/reviews/performance/overview-response-paint/README.md`) reanalisou seis traces e testou em outras 12 aberturas o efeito de separar a entrega dos dados de “Últimas execuções”. O intervalo da resposta de atividade ao LCP caiu 34,3 e 40,3 ms nas medianas pareadas. Quatro de seis aberturas ainda excederam 2.500 ms em cada condição e a prontidão completa piorou nas duas medianas. O produto segue com a entrega normal da lista.

Para continuar G-WEB, testar a antecipação da consulta de atividade na entrada direta da Visão geral, usando o período salvo e compartilhando o resultado com o painel. Comparar o LCP, a prontidão das últimas execuções, o número de pedidos e os estados de cobertura parcial e completa. O intervalo pós-resposta e a disputa com a lista já têm medidas por abertura (arquivo local `docs/reviews/performance/overview-response-paint/measurements.json`).

## Entrada direta de Execuções implementada e medida — 03/12/2026

O JAR candidato local (arquivo local `target/parity-packaged-executions-2026-12-03/candidate.jar`) antecipa os nove módulos da entrada direta de Execuções. As duas réplicas tiveram ganhos medianos pareados de LCP de 168 e 192 ms, com máximo frio de 2.320 ms e zero bytes de JS e fontes nas recargas. A atualização reaproveitou os nove módulos em cache. A verificação autenticada passou na raiz e em `/tenant` sob a CSP do host. A comparação usou um controle reconstruído antes da alteração, com os 32 JS idênticos ao pacote histórico. Relatório, limites e evidências (arquivo local `docs/reviews/performance/packaged-executions-preload/README.md`).

O próximo ponto de G-WEB é a Visão geral. Cinco de seis aberturas frias excederam 2.500 ms em cada pacote. O diagnóstico do elemento de LCP (arquivo local `docs/reviews/performance/mobile-lcp/README.md`) identificou o aviso de cobertura parcial. Investigar o intervalo entre a resposta de atividade e a pintura desse aviso antes de escolher uma alteração. A densidade da tabela de Execuções a 320 px e a atribuição dos alertas históricos de backend continuam abertas.

## Dependências estáticas medidas no perfil móvel — 03/12/2026

O ensaio de 36 aberturas frias (arquivo local `docs/reviews/performance/dependency-preload/README.md`) comparou o produto atual, a antecipação só da página e a antecipação de sua árvore de imports estáticos. Execuções atingiu os critérios para implementação com nove módulos, ganho mediano de LCP de 182 ms, prontidão 190 ms mais cedo e máximo de 2.352 ms. Na Visão geral o ganho mediano foi 132 ms, mas dois dos seis LCPs excederam 2.500 ms. Em Execuções, o fim da avaliação do entrypoint atrasou 302 ms na mediana. Coleta, verificação do grafo e análise concluídas em `target/parity-dependency-preload-2026-12-03`.

O incremento de produto elegível é aplicar a antecipação apenas na entrada direta de Execuções, gerando as URLs a partir do build. Preservar o contexto de montagem e a CSP do host. Comparar o pacote candidato com o JAR congelado e verificar cache aquecido e demais rotas. No pacote distribuído atual, a antecipação ainda depende do coletor de teste. A Visão geral, a densidade da tabela de Execuções a 320 px e a atribuição dos alertas históricos de backend seguem abertas.

## Antecipação isolada do módulo da rota avaliada — 03/12/2026

O experimento de LCP com e sem modulepreload (arquivo local `docs/reviews/performance/route-preload/README.md`) terminou no JAR congelado. O módulo foi pedido cerca de 1,5 s antes nos oito pares. O ganho mediano de LCP foi de 0 ms em Execuções e 2 ms na Visão geral, abaixo dos 100 ms previstos. A Visão geral com antecipação ainda atingiu 2.540 ms. A decisão foi manter o carregamento atual. As coletas do piloto e da rodada principal terminaram em `target/parity-route-preload-2026-12-03`.

Para continuar G-WEB, os traces por abertura (arquivo local `docs/reviews/performance/route-preload/measurements.json`) mostram outros arquivos ainda chegando imediatamente antes da avaliação da página. Um próximo contraste pode antecipar, por rota, também as dependências estáticas necessárias no primeiro render e medir o efeito sobre o entrypoint, o LCP e a prontidão. A decisão sobre essa alternativa permanece aberta. A pendência visual de Execuções a 320 px e a atribuição dos alertas de backend seguem no registro de 03/12.

## Elementos do LCP identificados — 03/12/2026

Concluído o diagnóstico das duas rotas móveis (arquivo local `docs/reviews/performance/mobile-lcp/README.md`) no JAR congelado. Em Execuções, o aviso da lista foi pintado 113–121 ms antes do fim da resposta de paginação. Na Visão geral, o título deu lugar ao texto de cobertura parcial 64–66 ms após o fim da resposta de atividade. Duas das seis aberturas instrumentadas excederam 2,5 s. Os resultados históricos e as pendências visuais e de backend continuam descritos abaixo.

O próximo experimento de G-WEB pode comparar a descoberta antecipada do módulo da rota com o carregamento atual, mantendo as duas rotas frias, os textos operacionais e a mesma fixture. O pedido atual do módulo começa entre 1,66 e 1,69 s nestas aberturas. Os tempos de cada evento (arquivo local `docs/reviews/performance/mobile-lcp/measurements.json`) e os traces existentes em `target/parity-lcp-2026-12-03` servem de referência.

## JAR final medido — 03/12/2026

As coletas previstas na pausa de 02/12 terminaram. O relatório integrado (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) reúne os tempos por bloco, os alertas, a revisão dos 24 pares visuais e a distribuição dos 19 alertas históricos do backend. As medições e hashes (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/evidence/browser-runtime.json`) identificam os brutos de cada rodada.

No JAR final, a abertura fria móvel de Execuções e Visão geral excedeu o orçamento de LCP de 2,5 s em seis de seis medições com o Node 22 do projeto. Uma rodada adicional com a versão da medição intermediária (Node 25.6.1) registrou quatro violações em seis. Todos os desktops passaram e o CLS ficou dentro do orçamento em ambas as rodadas. A CPU do host compartilhado variou entre as rodadas. Depois de 20 ciclos e da espera completa de 330 s, o heap pós-GC ficou em 12,328 MiB, crescimento de 3,276 MiB sobre a base aquecida e abaixo do limite de 5 MiB de crescimento.

Próximo incremento de G-WEB: identificar o elemento do LCP e alinhar download dos módulos, execução e pintura nas duas aberturas frias móveis. Em G-VISUAL, priorizar os controles acima da tabela de Execuções a 320 px, onde o primeiro viewport mostra uma execução frente às quatro da referência. Para atribuir os alertas históricos do backend, o protocolo prevê host controlado com captura do escalonamento do SO e calibração de overhead. As rodadas finalizadas estão em `target/parity-final-2026-12-02/release/{web,lifecycle,web-node25}`. A coleta intermediária interrompida está preservada em `final/lifecycle` sob a mesma raiz de 02/12.

## Pausa a pedido do usuário — 02/12/2026 às 23h02

Retomar pela medição do **JAR final** em `target/parity-final-2026-12-02/release/application.jar`. As verificações de funcionamento, segurança, recuperação nos quatro bancos, reconexão e cache terminaram. Os 24 pares de capturas estão em `target/parity-final-2026-12-02/release/visual/index.html`. A validação integrada (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) contém as evidências concluídas.

A comparação intermediária registrou oito alertas móveis. A nova versão carrega a busca e o calendário sob demanda e reserva a altura dos indicadores. Seus tempos e memória ainda precisam ser medidos. O coletor intermediário completou 20 ciclos de navegação e foi encerrado durante a espera de 330 segundos, a pedido do usuário. Preservar os dados parciais, sem tratá-los como resultado de retenção. A medição do primeiro pacote em `web-lifecycle` terminou e atendeu aos limites. A fila automática da versão final foi cancelada.

Amanhã, na raiz do repositório, executar os comandos abaixo em série. Os diretórios de saída devem ser novos. Depois, registrar os seis blocos, os alertas e o heap após 330 segundos no relatório e revisar as diferenças visuais e os 19 alertas de backend descritos abaixo.

```powershell
$release = 'target/parity-final-2026-12-02/release'
$collector = 'mohs-ui/frontend/tests/performance/browser-runtime.mjs'
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
node $collector --mode=baseline "--output=$release/web" "--jar=$release/application.jar" "--java=$java"
node $collector --mode=lifecycle --heap-snapshots=true "--output=$release/lifecycle" "--jar=$release/application.jar" "--java=$java"
```

## Estado atual — quatro telas integradas e verificadas no JAR, 02/12/2026

Visão geral, Jobs, Execuções e Capacidade operam com a API real. O histórico de 1h/6h/24h, os indicadores, a atenção e as execuções recentes estão integrados. Capacidade identifica o nó que respondeu e separa slots ocupados da fila. As rotas diretas de runners e políticas seguem disponíveis.

O relatório integrado (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/README.md`) reúne 1.412 testes Java, 37 unitários do frontend e 159 Chromium aprovados. O JAR local em `target/parity-final-2026-12-02/release/application.jar` tem SHA-256 `0f494b518c0a758ed69d23dd5aac1687ca2dfbbd3d651f3869cef115450b55fe` e 112 recursos web conferidos. O pacote foi exercitado com login, permissões, CSRF, sessão expirada, reenvio idempotente, vencimento do recibo, atualização com cache anterior, reconexão SSE e mudança externa do estado. A atribuição do retry foi observada em dois nós.

A carga mista (arquivo local `docs/reviews/performance/capacity-history-mixed/README.md`) concluiu 2.048 execuções e verificou retenção em H2, PostgreSQL, MySQL e SQL Server. A recuperação (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/recovery.md`) comprovou a preservação das projeções testadas e a retomada de trabalho antigo e novo nas quatro bases. A comparação visual (arquivo local `docs/reviews/frontend-parity/e3-e6-overview-capacity/evidence/visual-diff.json`) preserva as diferenças entre implementação e protótipo nas seis dimensões. Os 19 alertas anteriores de latência do backend aguardam atribuição causal. A pré-verificação WPR do Windows falhou novamente com `0xc5585011`. O protocolo do backend (arquivo local `docs/reviews/performance/http-boundaries/README.md`) registra as condições restantes. Os registros abaixo descrevem etapas anteriores.

## Registro anterior — histórico real de 1h/6h/24h, 02/12/2026

Implementada a leitura de atividade de E1b e o painel Histórico de execuções na
Visão geral. Totais e 24 intervalos vêm da mesma consulta. A marca de cobertura
nasce na instalação e avança antes da limpeza. A interface distingue contagem
observada de cobertura completa e restaura a janela ao recarregar. Para bancos
existentes, aplicar a [expansão manual](docs/06-data/migrations.md).

31 testes Java selecionados, 37 unitários do frontend e 42 cenários distintos
de navegador aprovados. No JAR real, uma execução manual terminou e as três
janelas mostraram os totais da API. Nos quatro bancos, 7.200 leituras medidas
sobre 10 mil registros atenderam aos limites por bloco. Maior p95 de 26,574 ms
em SQL Server. Ver protocolo, planos e resultados (arquivo local `docs/reviews/performance/activity-history/README.md`).
Baseline, logs e JAR verificado em `target/parity-activity-history-2026-12-02`.
Nenhuma migração em banco da aplicação, commit ou deploy.

Próximo incremento funcional: E1c, identificar o nó que respondeu e distinguir
slots ocupados de tarefas em fila antes de montar Capacidade. O histórico ainda
precisa de comparação de carga mista com scheduler e retenção ativos. A montagem
integral dos indicadores da Visão geral e os demais critérios continuam abertos.

## Estado atual — fase de SSE medida na Visão geral, 02/12/2026

Concluída a investigação prevista em 22/11. Nas 12 aberturas frias de desktop,
adiar a entrada em 1 s no ciclo do servidor reduziu a espera pela tela em
995–1.011 ms. No mesmo ponto do ciclo, as diferenças candidata menos controle
ficaram entre −8,9 e +9,4 ms. Nenhum contraste excedeu os limites registrados.
O alerta histórico de +303,4 ms permanece registrado. Mantidos os imports
paralelos. O relatório (arquivo local `docs/reviews/performance/overview-phase/README.md`)
contém protocolo, evidências e reprodução. Rodadas encerradas, JARs congelados,
artefatos em `target/parity-overview-phase-2026-12-02`.

Próximo incremento funcional proposto: E1b, histórico agregado real de
1h/6h/24h para a Visão geral. Começar pelo contrato de totais, intervalos
e cobertura da retenção, com baseline antes de mudar persistência. G-WEB
continua parcial, inclusive reload restrito e residual de heap. As pendências
de pacote, backend, Capacidade e validação integral seguem no plano.

## Estado atual — imports da Visão geral em paralelo, 22/11/2026

Implementados imports paralelos da página/gráfico apenas ao carregar a rota e
recuperação da navegação após falha do módulo do gráfico. Ler o
relatório (arquivo local `docs/reviews/performance/overview-route/README.md`) e o
protocolo com emenda anterior à coleta (arquivo local `docs/reviews/performance/overview-route/experiment.md`).
Esta entrada substitui a investigação de navegação prevista abaixo.
**G-WEB e paridade integral continuam parciais.**

Ordem fixa **A1 B1 B2 A2 A3 B3**, seis JVMs, concluída às **15:53:07 -03**:
48 carregamentos, 300 ações, 1.684 requests de navegador e 855 mensagens SSE.
512 fixtures SUCCEEDED por JVM, 3.072 no total; 128 IDs acumulados exatos em
cada browser. Sem falha funcional, JavaScript, rede inesperada ou overflow
reportado. Piloto separado `/host` + `/operations/jobs` passou; excluído das
latências principais. Nenhuma rodada principal foi repetida.

Primeira navegação restrita à Visão geral: **1,126–1,143 s → 0,951–0,957 s**,
ganhos pareados **170,3–191,6 ms (15,13–16,77%)**. Previsão cumprida em 3/3
pares; **zero alerta absoluto na candidata**, três nos controles. Distância
entre início dos downloads página/gráfico caiu de 194,6–206,8 para 0,8–1,0 ms;
sete leituras válidas já estavam disponíveis antes de cada clique restrito.
Margem para o limite de 1 s é de apenas 42,7–49,2 ms.

**Um alerta relativo preservado:** Visão geral fria desktop no par 3 passou
de **1.782,8 para 2.086,2 ms (+17,02%)**, acima do limite de 1.961,1 ms.
A segunda leitura SSE chegou 306,7 ms mais tarde, enquanto readiness subiu
303,4 ms; associação temporal não descarta regressão nem autoriza retirar o
alerta. Reloads restritos de Visão geral também pioraram: 1,464–1,748 para
1,907–1,915 s, ainda dentro do limite absoluto. JS/fontes frios subiram 637/632
bytes (Execuções/Visão geral); limites de bytes passaram.

**59 testes de navegador + 49 Node e 198 verificações passaram**, sem skips ou
flaky. Falhas iniciais preservadas: discovery serial, fixture com uma leitura
e recuperação do erro também reproduzida com router original. A emenda incluiu
AppLayout antes de piloto/coleta. Maven package passou; Java foi pulado nessa
execução. Os 183 testes Java anteriores são reutilizados apenas no escopo Java
inalterado, confirmado por bytes idênticos em todo o pacote fora do JAR da UI.

Exatamente dois inputs de produção alterados: `router.tsx` e `AppLayout.tsx`;
395 inputs finais conferidos. Candidata congelada:
`target/parity-overview-route-2026-11-22/candidate/application.jar`, SHA-256
`4eb7924f53856f81a776f276eee086453c28d957825a02857eac3ee9dc775625`.
519 artefatos brutos indexados, 340 evidências publicadas/verificadas;
949 brutos/462 publicados históricos intactos. 93 arquivos atuais do dist
conferem; 35 gzip válidos, 23 atuais. **141 extras no pacote = 117 históricos
+ 24 arquivos substituídos**, sem clean. Sem novo JFR/probe de custo Java.
Processos próprios encerrados; 8087/8080/4179 livres. **Nenhuma coleta pendente;
sem commit/push/deploy.**

Próximo incremento: registrar investigação da Visão geral fria com offsets de
entrada predefinidos em relação aos ticks SSE, preservando contrato de duas
leituras, controles/candidata congelados e alerta relativo. Quantificar a fase
antes de outra mudança de UI. Residual de heap +3,939 MiB, G-PACOTE, E1b/E1c/E5/E6,
19 alertas históricos de backend, ETW/host/overhead e gates integrais seguem
abertos. Entradas anteriores abaixo permanecem como histórico, não próximo passo.

## Estado atual — assets pré-comprimidos comparados, 22/11/2026

Implementada candidata isolada de gzip de JS/CSS com hash, gerado no build e
servido por negociação no resource handler. Ler o
relatório (arquivo local `docs/reviews/performance/asset-compression/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/asset-compression/experiment.md`).
Esta entrada substitui o próximo passo de compressão do contraste abaixo.
**G-WEB e paridade integral continuam parciais.**

Ordem fixa **A1 B1 B2 A2 A3 B3**, seis JVMs, concluída às **15:26:06 -03**:
48 carregamentos, 300 ações, 1.653 requests de navegador e 855 mensagens SSE.
Cada JVM confirmou 512 execuções iniciais e 40 adicionais SUCCEEDED, com 128
IDs acumulados corretos. Sem falha funcional, JavaScript, rede inesperada ou
overflow reportado. Piloto separado com `/host` e `/operations/jobs` aprovado
após corrigir o parser de heap do coletor; tentativa anterior preservada.

Execuções frias: **6,219–6,241 s → 3,011–3,025 s**. Visão geral fria:
**7,229–7,248 s → 3,461–3,504 s**. Reduções pareadas 51,45–51,67% e
51,55–52,16%; previsão cumprida nos três pares de ambas as páginas.
JS/fontes: 800.546 → 298.864 e 988.245 → 369.638 bytes, cerca de 63% menos.
Readiness/LCP frios passaram; LCP de Execuções tem apenas 44–52 ms de margem.
**Três alertas na candidata**, todos primeira navegação à Visão geral:
1,118–1,159 s contra 1 s. Os quinze alertas dos controles foram mantidos.
Desktop passou; fase de SSE continua afetando readiness/reloads da visão geral.

Probe de servidor: 500 requests de aquecimento + 1.000 medidos por JVM, 50/s,
dashboard/SSE ativo e 40 submissões a 2/s. 9.000 requests concluídos, sem erros
ou saturação. Nenhum limite absoluto/relativo foi excedido. Na candidata,
estáticos p95 1,619–1,722 ms; CPU 2,031–2,406 ms/request. Alocação ponderada
JFR subiu **8,35–9,69%**, abaixo do gatilho de 20%; não omitir esse custo.
Cinco janelas tiveram compilação >100 ms; a sexta não prova regime estável.
JFR sem DataLoss, GC máximo 1,603 ms, host até 32,60% CPU. G1/heap 128–512 MiB
mantidos, sem tuning adicional justificado neste probe. Warmup limitado,
overhead e host compartilhado impedem fechar G-JVM integral.

**183 testes Java/16 suítes + 37 frontend + nove do coletor passaram**;
194 verificações de correção/proveniência aprovadas. Os 23 novos casos de
recursos falharam antes da implementação. Quatro inputs de produção alterados,
395 finais conferidos. Os 186 arquivos frontend originais foram preservados;
22 gzip decodificam exatamente; 91 arquivos atuais do dist conferem com o JAR.
Segurança, CSRF, Vary/304, HEAD/ranges e mounts foram exercitados no escopo
documentado. Cache observado: `max-age=31536000, immutable`, sem diretiva
`public` ou `private`; HTML continua `no-store`.

Candidata congelada: `target/parity-asset-compression-2026-11-22/candidate-03/application.jar`,
SHA-256 `1e058aa82fe880c9246d0d0ad4480bbe5c1bc46a2b35afc3077831968eaa3238`.
Root selado com 533 artefatos indexados; 275 evidências publicadas/verificadas.
Os 416 brutos e 187 publicados das duas campanhas anteriores estão intactos.
Preservadas a candidata rejeitada por gzip anterior à reescrita final do Vite,
a falha de parser do piloto e a expansão JFR que excedeu o limite de string
do Node. Nenhum desses dados foi usado como resultado principal aprovado.
Processos próprios encerrados; 8087/8080 livres. **Nenhuma coleta pendente;
sem commit/push/deploy.**

Próximo incremento: investigar isoladamente a primeira navegação à Visão geral
na candidata, mantendo o orçamento de 1 s e distinguindo dependências/execução
de espera por dados; registrar novo protocolo antes de mudar a tela. Preservar
controle e roots históricos. Os 117 assets excedentes precisam de preparação
de pacote separada. Residual de heap +3,939 MiB, E1b/E1c/E5/E6, 19 alertas
históricos de servidor, ETW/host/overhead e gates integrais continuam abertos.

## Estado atual — contraste CPU/rede concluído, 22/11/2026

Continuação de G-WEB com **o mesmo JAR congelado, sem mudança de produção**.
Ler o relatório (arquivo local `docs/reviews/performance/browser-factorial/README.md`) e o
protocolo registrado (arquivo local `docs/reviews/performance/browser-factorial/experiment.md`).
Esta entrada substitui o próximo passo CPU-only/network-only da baseline abaixo.
**Paridade integral e os limites de navegador continuam abertos.**

Matriz fixa de 16 browsers, quatro por condição, todos em 390×844:
U sem restrição; C CPU 4×; N rede 150 ms/1,6 Mbit/s; B combina CPU/rede.
Ordem U C B N / C N U B / N B C U / B U N C, concluída às **14:06:31 -03**.
**64 carregamentos, 400 ações, 2.198 requests e 1.191 mensagens SSE**; 512
execuções SUCCEEDED, 128 IDs acumulados corretos. Sem erro funcional, JavaScript,
rede inesperada ou overflow reportado. Piloto separado de quatro condições
aprovado; suas latências não entram na análise principal.

**40 alertas**, cinco em cada N/B; U/C passaram nos mesmos limites restritos.
Rede isolada reproduziu **95,6–95,9% do excesso de tempo frio em Execuções** e
**94,8–96,8% em Visão geral**, frente a U. Previsão registrada satisfeita em
4/4 blocos para cada página. Não são parcelas causais aditivas de CPU/rede.
Execuções frias: N 5,974–5,983 s; B 6,234–6,244 s. Visão geral: N
6,941–7,019 s; B 7,218–7,281 s. LCP e primeira navegação à Visão geral também
excederam limites em todas N/B. Fase das duas leituras SSE afeta readiness.

608 observações frias de JS/fontes sem Content-Encoding, com comprimentos
conferidos contra o pacote. Mesmos recursos/bytes em todas as condições:
800.546/988.245 bytes transferidos; reload zero. Estimativa **offline**, posterior
à coleta: gzip nível 6 apenas no JS reduziria corpos JS+fontes de 795.746 para
293.320 bytes (Execuções) e de 982.916 para 363.495 (Visão geral), cerca de **63%**.
Nenhum arquivo servido/comprimido foi alterado; isso **não é ganho de latência
medido**, nem prova de cumprimento dos limites.

**Sete testes unitários do coletor/análise e 120 verificações passaram**.
393 inputs de produção iguais à baseline; 69 arquivos do dist conferem com
o JAR SHA-256 `9b4fa171361d43b53cb7c8ae67fc31278f568cd1f8df217b06a83cc488557130`.
Sem rebuild nem nova suíte Java. Root `target/parity-browser-factorial-2026-11-22`
selado com 236 artefatos; 104 evidências publicadas e verificadas. Os 180 arquivos
brutos/83 publicados da baseline anterior também conferem sem alterações.
Controladores exit 0, JVMs próprias encerradas, 8087/8080 sem listeners.
**Nenhuma coleta pendente; sem commit/push/deploy.**

Próximo incremento: registrar candidata isolada de assets públicos com hash
pré-comprimidos, fallback identity e negociação/cache/mounts verificados, então
comparar com o JAR controle e os mesmos limites. Se alterar o serving Java,
executar também os gates Java/runtime aplicáveis. Não ativar compressão global
de HTML transformado/API como atalho. Lazy loading adicional é outra candidata,
se necessário. Preservar os roots históricos e os 117 assets excedentes até uma
preparação de pacote isolada. Residual de heap +3,939 MiB, E1b/E1c/E5/E6,
19 alertas históricos de servidor, ETW/host/overhead e gates integrais continuam
abertos; os detalhes anteriores abaixo mantêm validade.

## Estado atual — baseline do navegador real concluída, 22/11/2026

Avançado G-WEB com o JAR real e backend H2 isolado. Ler o
relatório (arquivo local `docs/reviews/performance/browser-runtime/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/browser-runtime/experiment.md`).
**Paridade integral continua aberta; produção não mudou.** A captura ETW,
controle do host e overhead do diagnóstico HTTP anterior continuam pendentes.

Seis novos browsers em ordem D1 → M1 → M2 → D2 → D3 → M3 concluíram
**24 carregamentos, 150 ações, 830 requests e 440 mensagens SSE**. Cohort fixa
de 512 execuções `every-job2`, todas SUCCEEDED; lotes de oito até 128 IDs,
busca fora da primeira página, detalhes, ordenação e cinco rotas reais.
Sem falha funcional, erro JavaScript/rede inesperado ou overflow reportado.

**15 alertas de orçamento, todos repetidos nas três rodadas restritas:**
Execuções fria pronta em 6,216–6,261 s; Visão geral fria em 7,215–7,259 s;
LCP das duas telas acima de 2,5 s; primeira navegação à Visão geral em
2,442–2,459 s. Perfil sintético: 390 px, CPU 4×, 150 ms, 1,6 Mbit/s.
Desktop dentro dos limites. Não tratar três browsers como percentis de campo.
JS/fontes frios: 800.546/988.245 bytes; reload sem transferência desses recursos.
As duas restrições foram combinadas: ainda não separar causa CPU/rede/parse/fonts.

Ensaio de ciclo de vida separado concluído às **13:51:56 -03**:
outras 512 execuções SUCCEEDED; 20 ciclos em 300,012 s + 330,030 s de repouso,
214 ações, 248 requests e 1.590 mensagens SSE. Heap após GC:
10,968 → 14,907 MiB (**+3,939 MiB / 35,91%**); dentro do limite registrado
max(20%, 5 MiB), mas residual sem atribuição. DOM 840, documentos 1 e stream 1
mantidos; listeners 1.160 → 1.161. Pico transitório preservado; não afirmar
ausência de vazamento ou soak prolongado. Host compartilhado chegou a 32,36% CPU.

**36 testes frontend + quatro controles unitários aprovados**, mais controle
positivo de navegador com stall/CLS/Event Timing. Piloto 01 falhou no relógio
do harness ao selecionar por pointerup; preservado. Piloto 02 passou nos dois
perfis. Contagem de streams distingue loaders de documentos recarregados.
Maven package exit 0 com `-DskipTests`; não é nova suíte Java. Os 69 arquivos
do dist conferem com o JAR, que também contém **117 assets extras antigos**.
Pendência de empacotamento registrada; não executar clean para removê-los sem
preservar as evidências. JAR SHA-256 e manifestos no relatório.

Root novo: `target/parity-browser-runtime-2026-11-22`. Baseline e lifecycle
terminaram com controlador exit 0, sem repetição seletiva. 393 inputs de produção
por coleta e fontes dos coletores registrados. Evidências compactas em
`docs/reviews/performance/browser-runtime/evidence`; JARs e logs completos locais.
**Nenhuma coleta pendente.** A prévia 8080 já estava desligada ao retomar;
8087 foi encerrada pelo controlador. Esta entrada substitui o estado de prévia
ativa do registro de 21/11 abaixo. Sem commit/push/deploy ou alterações de sistema.

Próximo incremento de navegador: registrar contraste CPU-only/network-only ou
uma mudança isolada no carregamento de assets, usando esta baseline e os mesmos
limites. Investigar o residual de heap com retentores/controle de instrumentação
antes de atribuir causa. Corrigir assets excedentes em preparação isolada do
pacote, preservando target histórico. E1b/E1c/E5/E6, os gates integrais, os 19
alertas de servidor, warmups limitados e demais lacunas históricas seguem abertos.

## Prévia local ativa — 21/11/2026, 19:20 -03

Aplicação recompilada com frontend e iniciada a pedido do usuário:
**http://localhost:8080/mohs-ui/**. Health UP, painel/API/assets HTTP 200 e
27 jobs registrados. Bind solicitado em 127.0.0.1, H2 em memória.
Java PID **40424**, sessão gerenciada **19330**; processo conferido pela linha
de comando e pelo log de startup. Conferir health/processo antes de reiniciar.
O serviço foi deixado ligado; dados locais somem ao encerrar a JVM.

Build de startup: `mvn -q -pl mohs-demo -am package -DskipTests`, exit 0;
não representa nova execução da suíte Java. Logs, hash do JAR e verificação em
`target/local-preview-20261121-191742/preview-process.json` e `backend.log`.
O ponteiro `target/current-local-preview.txt` indica essa pasta.
Esta entrada substitui o estado de preview desligado dos diagnósticos abaixo;
os resultados e impedimentos de performance continuam válidos.

## Estado atual — coletores HTTP validados; captura de SO indisponível, 21/11/2026

Concluída a validação dos coletores de fronteiras HTTP. Ler o
relatório (arquivo local `docs/reviews/performance/http-boundaries/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/http-boundaries/experiment.md`).
**Paridade continua aberta; nenhuma nova comparação B/C foi iniciada.**
O preflight WPR CPU.Light falhou com `0xc5585011`: a sessão não conseguiu habilitar
a política de profiling. Não há ETL de scheduling. Não houve elevação nem alteração
de política. Host ainda compartilhado; overhead da instrumentação não calibrado.

Novo `HttpBoundaryTrace`, apenas em testes e opt-in por `mohs.http.boundaryTrace`,
registra accept da conexão, enqueue/start/end do despacho Tomcat, valve e filtro.
Delega ao executor/fila originais e preserva seu shutdown. IDs correlacionam
requests/despachos; marcadores JFR incluem identidade Java/SO. Cliente registra
GC, gaps do sampler e 32 trocas de relógio antes/depois, com intervalos de offset
sem supor rede simétrica. Buffers limitados têm contadores de perda explícitos.
Defaults e fronteira de latência response-end mantidos; produção intacta.

Três testes finais passam (zero falhas/erros/skips): conexões novas/reutilizadas,
fila retida versus servlet retido por 60 ms e perda por limite de buffer. Autoteste
Node valida offset conhecido em 64 bandas, stall de 40 ms, observação de GC e
overflow. Autoteste HTTP anterior também passa. Primeira execução passou; segunda
reforçou a asserção de despacho único. Fontes finais e XML preservados.

**Piloto PostgreSQL único concluído às 19:05:35 -03, Maven exit 0.**
Root `target/parity-http-boundaries-2026-11-21`, `boundary-pilot-01-postgres`.
4 s warmup + 8 s medidos: 60 SUCCEEDED, 106 requests correlacionados exatamente
com accept/despacho/filtro/JFR, sem perda, erro funcional ou DataLoss. 305 eventos
servidor (13 accepts/186 despachos/106 requests), seis conexões ordinárias e 100
requests reutilizados. Controle pg_sleep em 102,169 ms, oito observações.
Bandas mínimas de relógio: 0,3534/0,2613 ms. Cliente capturou 18 intervalos GC.

**Limite novo confirmado:** sampler configurado para 5 ms apresentou mediana
15,271 ms, p95 16,147 ms e máximo 20,296 ms. Ele não resolve sozinho as caudas
de aproximadamente 5 ms; não atribuir gaps a CPU/GC/SO sem evidência adicional.
Os tempos do piloto incluem startup e não são resultado de paridade ou overhead.
Tomcat 11.0.27, JDK 25.0.3+9, Node 22.23.5, PostgreSQL 16-alpine com digest anterior.
O lookup inicial errado de postgres:17 foi preservado e corrigido pelo log real.

Snapshot de 2.161 arquivos, freeze de 581 inputs e dez fontes de ferramentas
copiadas antes do piloto. Todos os 1.639 artefatos brutos anteriores (1.292 + 347)
permanecem intactos. Evidências/manifestos/verificação publicados no relatório.
JVMs de teste/build e containers encerrados, preview desligado, Rancher mantido.
Sem clean/reset/commit/push/deploy; não sobrescrever evidências indexadas.

Próxima coleta depende de sessão/host controlado capaz de capturar scheduling
ETW. Validar perfil CSwitch/ReadyThread e perdas, resolver callbacks/scheduling
do cliente na escala necessária, calibrar overhead completo em blocos on/off e
registrar precisão/réplicas antes de nova comparação B/C. Não repetir campanhas
de latência com a mesma lacuna. Os 19 alertas, dois warmups limitados e demais
gates anteriores continuam abertos. Nenhuma coleta iniciada ficou pendente.

## Estado atual — atribuição do polling PostgreSQL concluída, 21/11/2026

Concluído o diagnóstico dos alertas repetidos de runners/nodes. Ler o
protocolo (arquivo local `docs/reviews/performance/polling-latency/experiment.md`) e o
relatório e evidências (arquivo local `docs/reviews/performance/polling-latency/README.md`).
**Produção intacta; paridade integral continua aberta.** As quatro JVMs novas
não reproduziram o gatilho relativo de p95. Isso não elimina os 19 alertas nem os
dois aquecimentos PostgreSQL limitados da campanha anterior.

Reanalisadas 768 requisições medidas das 16 JVMs anteriores, com hashes conferidos.
Os quatro endpoints atingem seus máximos no mesmo batch em cada candidata PG
(195 s em C1, 180 s em C2); o padrão também ocorre em outros bancos/controles.
Runners não consulta banco. Medianas candidatas menores, p95 igual ao máximo de
12 amostras. Nenhuma pausa GC coincide, inclusive com margem de ±2 ms. Sem spans
HTTP nas gravações antigas, a causa daqueles picos permanece sem atribuição.

**Campanha principal concluída às 17:39:05 -03, controlador e quatro Maven exit 0.**
Root `target/parity-polling-latency-2026-11-21`: B1 → C1 → C2 → B2, 120 s de
aquecimento + 300 s medidos. **8.400 novas conclusões SUCCEEDED**, 6.000 submissões
medidas, 14.896 requests correlacionados exatamente uma vez, 640 polls medidos
(40/família/JVM). Zero perda, duplicação, retry, erro funcional ou DataLoss JFR.
32 verificações HTTP e oito de scheduler passam; sem alertas relativos registrados
de HTTP/scheduler/recursos, sem limitações de warmup ou cobertura. Todos os controles
pg_sleep(0.1) foram capturados (102,013–102,675 ms; oito observações cada).

Só dois polls cruzaram os limiares originais do conjunto de cauda: runners B2
5,323 ms e C2 5,487 ms. Seus spans do filtro levam 0,111/0,519 ms; 97,9%/90,5%
do tempo do cliente fica fora deles. Ambos usam conexões novas (42 novas/598
reutilizadas no conjunto). Não há SQL/borrow nem pausa GC sobreposta, inclusive
na expansão ±2 ms. Callbacks medidos de validação não explicam todo o residual.
Conexão nova não prova causalidade: o intervalo antes do filtro ainda mistura
cliente, transporte e aceitação/despacho/fila HTTP. Não extrapolar para os picos
antigos, nem alterar produção para fazer o alerta desaparecer.

Três flags exploratórias de CPU por thread permanecem no relatório: jobs C1/C2
e overview C2. Contador quantizado em 15,625 ms não resolve handlers menores que
1 ms; zero não significa ausência de CPU. Host compartilhado: picos 54/51/52/23%
em ordem, 150 amostras host/RSS por janela e lacuna máxima 2,020 s. Duas réplicas
por braço, instrumentação sem overhead calibrado e host variável limitam inferência.

Piloto separado passou: 60 sucessos, 106 requests, DataLoss zero; autoteste do
cliente passou. Harness acrescenta apenas duração limitada opt-in (default 90 s)
e timings opt-in; fronteira de latência preservada. Produção não mudou; reactor
anterior de 1.382 testes preservado, não repetido para este diagnóstico.
Snapshot de 2.145 arquivos, 571 inputs/braço e só Engine/WorkQueue diferentes
entre braços. Ferramentas/protocolo anteriores à coleta têm fonte e hashes salvos;
análises posteriores têm proveniência explícita. Todos os 1.292 artefatos brutos
anteriores permanecem intactos. Evidências e manifestos publicados no relatório.

**Nenhuma coleta ou análise principal pendente.** JVMs de teste/build e containers
encerrados, preview desligado; Rancher mantido. Rota WSL 172.19.3.124 só no processo.
Sem clean/reset/commit/push/deploy. Não sobrescrever raízes nem artefatos indexados.

Próximo incremento para fechar polling: protocolo/root novos, host controlado e
timestamps correlacionados de event loop/GC do cliente, socket accept/despacho/
entrada do filtro no servidor e scheduling do SO, com calibração de relógios e
overhead. Definir precisão/réplicas antes da coleta e manter reutilização de
conexões como estrato observado. Os alertas de admission MySQL/SQL Server e os
dois warmups anteriores continuam abertos, assim como G-JVM/G-DB integrais,
capacidade/soak, caudas PG históricas, spills SQL Server, browser real e E1a/E4/E7.
Histórico anterior abaixo permanece válido.

## Estado atual — sondagens de shards reduzidas e medidas, 21/11/2026

Concluído o incremento de redução das sondagens adicionais no H2. Ler o
relatório e resultados (arquivo local `docs/reviews/performance/shard-probe/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/shard-probe/experiment.md`).

`Engine.claimAndDispatch` agora permite a consulta de existência após um passe
completo que não consumiu a capacidade de claim, inclusive quando encontrou trabalho.
A consulta continua fresca; resultado positivo ou falha retorna ao claim no mesmo
tick. Passes cheios/incompletos e saturação mantêm o caminho anterior. Elegibilidade,
wake após commit e backoff não foram alterados. `WorkQueue.java` mudou só em Javadoc.

Três regressões falharam na produção anterior e passaram com a mudança. Suíte
afetada: 96 testes. Primeiro reactor: 1.093 testes, um erro na fixture de shutdown.
Replay controlado demonstrou que o segundo interrupt liberava o resultado antes
da revogação. Fixture corrigida com espera limitada que tolera sinais repetidos,
mantendo asserções de fencing/reclaim e acrescentando verificação de bloqueio após
revogação. Produção de shutdown intacta. Falha, fonte anterior e dois replays preservados.
Reactor final: **1.382 testes/142 suítes, zero falhas/erros/skips**, incluindo os
21 casos do diagnóstico de wake (20 sinais imediatos e um futuro sem sinal).

**Campanha concluída às 15:33:38 -03, controlador e todos os 16 Maven com exit 0.**
Ordem H2 → PostgreSQL → MySQL → SQL Server, cada banco B1 → C1 → C2 → B2;
120 s de aquecimento e 90 s medidos. **16.800 novas conclusões SUCCEEDED**, 7.200
submissões medidas, 29.792 requests e 17.040 envelopes SSE. Zero perda, duplicação,
retry ou erro funcional. Todos os controles e candidatos atendem aos limites
absolutos: 128 verificações HTTP e 32 de scheduler. Sem repetição seletiva.

**Melhoria estreita aceita:** H2 reduz statements JDBC/s em **30,04–30,27%** contra
ambos os controles, acima da meta de 20%. Despacho p95 mantém 28,3–28,6 ms.
Consultas de candidatos caem de 134.464 para 67.264: exatamente 67.200 = 1.050 × 64,
um passe vazio eliminado por submissão. Outros bancos reduzem a taxa em cerca de
30–32%. Isto mede carga esparsa de um nó com 64 shards; não prova capacidade.

**Paridade integral permanece aberta:** 19 alertas relativos de latência (17 HTTP
e duas visões duplicadas de admission/submit). Polling tem 12 amostras por família;
runners/nodes PostgreSQL excedem o gatilho nas duas candidatas. MySQL C2 e SQL Server
C2 têm admission p95 20,70%/23,71% acima do maior controle. Dois aquecimentos
PostgreSQL têm READY final +1; compilação de todos ficou abaixo de 500 ms nos 20 s
finais. Limites e flags preservados, sem atribuir causa ainda.

Cobertura completa: 45 amostras de host/RSS por janela, maior lacuna 2,019 s,
zero erro/overrun de monitor e zero DataLoss JFR. Host compartilhado chegou a 42%
CPU. 144 planos conferidos, SQL idêntico entre braços; escolhas de planos variam
em fixtures pequenas. Sem spill nestes planos; histórico continua aberto.

Baseline de 2.135 arquivos e 571 inputs por braço em
`target/parity-shard-probe-2026-11-21`, hashes conferidos. Não sobrescrever nem
executar `clean`. Piloto H2 separado: 60 conclusões, 106 requests, nove planos.
Evidências compactas, manifestos e verificações estão no relatório; JFRs e arquivos
grandes permanecem no target. **Nenhuma coleta ou análise principal pendente.**
JVMs de teste/build e containers encerrados; preview desligado. Rancher iniciado
com configuração existente; rota WSL 172.19.3.124 aplicada só ao processo.
Nenhum commit/push/deploy. Histórico anterior abaixo permanece válido.

Próximo incremento: investigar os alertas repetidos de polling runners/nodes no
PostgreSQL, começando pelos timestamps de requests e JFR já preservados. Nova
medição requer novo protocolo/root, amostragem de polling suficiente e controle
do host; manter visíveis os dois aquecimentos limitados e alertas de admission.
G-JVM/G-DB integrais, capacidade/soak, caudas PostgreSQL históricas, spills SQL Server,
browser real e demais itens de E1a/E4/E7 permanecem abertos.

## Estado atual — wake imediato corrigido e medido, 19/11/2026

Produção alterada somente em `MohsImpl.scheduleAt` e no loop/await do `Engine`:
comparar o instante solicitado antes do arredondamento e fazer uma espera no piso
após wake explícito cujo primeiro tick ficou vazio. Elegibilidade persistida intacta.
12 falhas reproduzidas antes; só o comparador deixa 1 falha; correção completa passa.
98 testes afetados e suíte ampliada de **1.378 testes/141 suítes**, zero falhas/erros/skips.
Diagnóstico de 21 casos atualizado para o contrato corrigido, original preservado.

Ler relatório e resultado (arquivo local `docs/reviews/performance/immediate-wake/README.md`) e
protocolo (arquivo local `docs/reviews/performance/immediate-wake/experiment.md`).
Campanha `target/parity-immediate-wake-2026-11-19` concluída: 16 JVMs nos quatro
bancos, baseline-1 → candidate-1 → candidate-2 → baseline-2, 60 s de aquecimento
e 90 s medidos. **12.000 novas conclusões SUCCEEDED**, 21.280 requests e 12.255
envelopes SSE, zero perda/duplicação/erro funcional. Todas as oito candidatas
atendem aos limites absolutos. H2 despacho p95 **196,5 → 28,0–28,1 ms**.
As três violações absolutas são dos controles: duas H2 e uma MySQL.

**Aceite de desempenho parcial:** H2 aumentou a taxa de statements JDBC
**21,5–21,6%**, acima do gatilho de 20% nas duas candidatas. Mais consultas de
candidatos por shard dominam o aumento de contagem; causalidade completa da
cadência ainda não demonstrada. Outros cinco alertas relativos de polling têm
12 amostras/família/JVM e não se repetem na segunda candidata; estão preservados.
Dez aquecimentos limitados por compilação, host compartilhado com CPU até 61%.
JFR sem DataLoss; 144 planos conferidos, SQL idêntico entre tratamentos. Não há
spills nestes planos; cauda PostgreSQL antiga e spills históricos continuam abertos.

**Sessão 52129 encerrada com exit 0 às 22:58:46 -03.** Quinze Maven exit 0
observados; PostgreSQL candidate-2 passou o teste após reinício do controlador,
mas seu exit Maven é desconhecido (`completed-recovered`). Tem só 26 amostras
RSS/25 do host e lacuna final de 40,314 s; dados da aplicação/gerador/JFR completos.
Retomada preservou ordem e rodadas. Nenhuma repetição seletiva.

Baseline original de 872 arquivos intacto; `baseline-measured` só sobrepõe o mesmo
harness de captura de planos após a carga. 669 inputs por versão e hashes de
scripts/gerador conferidos, sem divergência. Evidências compactas, manifestos,
analisadores e verificações finais estão no relatório; JFRs e registros grandes
continuam no target. **Não executar clean nem repetir esta campanha.** Não há
coleta ou análise principal pendente. JVMs de teste/build e containers encerrados,
preview desligado. Nenhum commit/push/deploy ou ajuste de heap/GC/pool/poll/SQL/índice.

Próximo incremento: investigar e reduzir ou justificar as sondagens adicionais
de shards no H2 preservando wake após commit, elegibilidade e backoff ocioso.
Usar novo baseline/protocolo e tratar estabilidade do aquecimento e cobertura do
host; não alterar limites retroativamente. G-JVM/G-DB integrais, capacidade/soak,
browser real, histórico agregado e demais itens de E1a/E4/E7 permanecem abertos.
Os registros abaixo são o histórico dos incrementos anteriores.

## Estado atual — atribuição HTTP concluída, 19/11/2026

**Mecanismo H2 demonstrado; correção e aceite integral permanecem pendentes.**
Ler relatório (arquivo local `docs/reviews/performance/dashboard-attribution/README.md`) e
protocolo (arquivo local `docs/reviews/performance/dashboard-attribution/experiment.md`).
Produção intacta. O recibo arredonda scheduledAt para cima em microssegundos;
quando Clock repete o instante com fração menor, a condição no callback suprime
o wake local. Não é o wake seguido de claim vazio proposto inicialmente.

Seis JVMs H2/PostgreSQL, controle anterior → tracing → controle posterior,
terminaram com Maven 0. **4.500 novas conclusões SUCCEEDED**, 7.980 requests,
4.585 envelopes SSE; zero perda, duplicação ou falha funcional. No tracing H2,
277/450 callbacks medidos ficaram 100–900 ns antes do recibo. **166/166 despachos
>100 ms** tiveram essa supressão e claim correlacionado; mediana de park até o
claim 182,47 ms. Nos 173 casos já devidos, despacho p95 3,51 ms. Reprodução JDBC
determinística aprovada: 21 casos em um teste, sem corrigir produção.

Três violações de despacho H2: p95 194,24/195,54/194,84 ms. PostgreSQL não repetiu
a cauda histórica: 540 buscas medidas <58 ms; causa permanece aberta. Correlação
por ID/thread/PID validada com pg_sleep, 107.768 observações e 1.261.416 spans
nas duas JVMs instrumentadas, contagens conferidas e nenhum DataLoss reportado.
Não atribuir o episódio antigo à IDE/GC/rede por ausência de reprodução.

Quatro aquecimentos limitados por compilação. Seis alertas de cadência RSS:
37–39 amostras/janela, intervalo máximo 2,464 s, devido a espera de 2 s mais WMI.
Sampler do alvo tem 90 amostras/janela. Nenhuma JVM inesperada nas amostras, mas
serviços Windows e CPU do host até 39% impedem afirmar isolamento. Tracing tem
custo observado; não prometer overhead zero. 18 planos conferidos, SQL igual
entre modos. Gates integrais e violações históricas continuam abertos.

Baseline de 832 arquivos, 681 inputs medidos e 634 arquivos de produção conferidos em
`target/parity-dashboard-attribution-2026-11-19`; evidências e manifestos no
diretório do relatório (404 artefatos brutos/407 publicados). Pilotos, logs, JFRs e extrações preservados. Analisadores
executados; sessão **73659 encerrada**. **Não executar clean nem repetir estas
seis rodadas.** Nenhuma coleta ou análise principal ficou pendente.

Próximo incremento: correção isolada do wake imediato, cobrindo arredondamento
e backoff se o primeiro tick ainda não vê trabalho. Preservar a regra de não
executar antecipadamente; trocar só o comparador não prova latência. Registrar
novo protocolo/baseline e validar cenários afetados antes de aceitar a correção.
PostgreSQL exige uma cauda nova com correlação antes de ajuste de transporte;
spills SQL Server são investigação separada. Paridade, capacidade/soak, browser
real, histórico agregado e demais itens do plano continuam pendentes.

Prévia estava desligada e permanece desligada; alvos/geradores e containers
encerrados. Rancher iniciado com configuração existente, sem mudança global de
rede. Nenhum commit/push/deploy, migração, SQL/índice ou ajuste heap/GC/pool/poll.

## Prévia local ativa — 18/11/2026, 22:56 -03

Aplicação recompilada com frontend e iniciada a pedido do usuário:
**http://localhost:8080/mohs-ui/**. Health UP, bind 127.0.0.1, H2 em memória.
Java PID **45000**, sessão **92492**; conferir porta/processo antes de reiniciar.
Logs, hash do JAR e verificação HTTP/assets em
`target/local-preview-20261118-225505/preview-process.json` e `backend.log`.
A prévia foi deixada ligada; os dados locais somem ao encerrar a JVM.
Esta atualização substitui o estado de preview desligado registrado na campanha abaixo.

## Estado atual — campanha HTTP/SSE concluída, 18/11/2026

**Validação funcional concluída; desempenho e paridade integral continuam abertos.**
Ler o relatório (arquivo local `docs/reviews/performance/dashboard-http/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/dashboard-http/experiment.md`).
Nenhum código de produção mudou. Novo harness com Tomcat real, gerador Node externo,
scripts e dependência web de teste no benchmark; 634 arquivos de produção idênticos.

Oito JVMs nos quatro bancos, com ordens scheduler→dashboard e inversa, terminaram
com Maven 0. **12.000 novas execuções SUCCEEDED**, IDs/handlers/attempts conferidos,
zero perda/duplicação/erro funcional. **16.640 requests (9.984 medidos)**; 7.200
submissões medidas. **6.125 envelopes SSE**, cinco famílias e reconexões corretas,
maior intervalo overview 2,039 s. Gerador sem perdas, p99 de atraso ≤37,95 ms.

**Quatro violações em 104 verificações de orçamento:** despacho H2 p95 de
186,89/192,96/193,24 ms em três fases (limite 100); browse PostgreSQL ab p99
581,51 ms (limite 200). Nenhum gatilho relativo se confirmou nas duas réplicas.
Quatro aquecimentos limitados: dois por compilação H2, um por variação de admissão
SQL Server e um pelo endpoint READY 0→1 do verificador conservador.

JFR sem DataLoss reportado. GC medido máximo 10,091 ms; sobreposição dos 508
despachos >100 ms com GC ≤1,662 ms. Caudas H2 sobrepõem `Engine.awaitWork` em
mediana 180–200 ms. As buscas PostgreSQL >500 ms coincidem com esperas de socket
JDBC, sem GC; causalidade ainda aberta. Um servidor Maven do IntelliJ/JDK25.0.5
surgiu às 22:05:31 durante a campanha e limita o controle do host; foi mantido.
Os alvos medidos usaram JDK25.0.3. Não atribuir as caudas à IDE sem nova evidência.

24 planos conferidos, mesmas consultas por ordem, binds/anchors próprios. SQL Server
ba tem avisos `SpillToTempDb` nos planos posteriores de 6h/24h. Logs principais:
200 prelogins, oito avisos API local, dois H2/dev, zero ERROR e zero aviso Hikari
de shutdown. Isso não fecha G-OBS, capacidade, soak ou o browser real.

Baseline de 764 arquivos em `target/parity-dashboard-http-2026-11-18/baseline-source`;
678 entradas medidas conferidas. **540 artefatos brutos e 364 publicados/indexados**.
Pilotos 01/02 falhos e 03 funcionalmente aprovado preservados. Sessão **80683 encerrada**;
nenhuma rodada principal repetida. Não executar clean nem repetir estas oito rodadas.
Alvos/geradores e containers encerrados; preview segue desligado. Sem commit/push/deploy.

Próximo incremento: protocolo próprio em host controlado para atribuir espera/wake
H2 e socket PostgreSQL, com marcadores tick/wake/commit e correlação por request;
investigar escolhas/spills SQL Server separadamente. Não ajustar heap/GC/pool nem
produção por hipótese ainda não demonstrada. Os demais itens de paridade e as
violações históricas continuam válidos. Runner/analisadores estão no relatório.

## Registro anterior — normalização otimizada e validada, 18/11/2026

**Otimização mantida; paridade e aceite integral de desempenho continuam abertos.**
Ler o relatório (arquivo local `docs/reviews/performance/execution-normalization/README.md`) e o
protocolo (arquivo local `docs/reviews/performance/execution-normalization/experiment.md`).
Somente `ExecutionBrowseQuery.java` mudou em produção: varredura Mn/Mc/Me no lugar
da regex, preservando NFD/lowercase ROOT/strip, UTF-16 e os resultados/cursors.

**169 testes funcionais passaram** (122 API, 28 JDBC/quatro bancos, 19 REST).
Equivalência: 17 exemplos explícitos, 1.114.112 pontos de código e 10.000 sequências
mistas determinísticas. A mutação omitindo Mc foi detectada em três exemplos,
restaurada e seguida pela suíte normal. Nenhum teste funcional pulado.

Campanha concluída: **20 JVMs, 552 blocos/52.824 operações medidas**. Doze leituras
A→B→A nos quatro bancos; oito cargas mistas com a mesma busca e ordem A/B alternada.
**Alocação caiu 2,59–3,28 MiB por busca textual contra ambos os controles**, nas 16
combinações de banco/filtro/concorrência. 360 blocos de leitura dentro dos budgets,
zero violações JDBC e zero gatilhos de regressão nas células medidas. Latência/CPU
não melhoraram uniformemente; H2 variou entre controles. Não prometer ganho geral.

Carga mista: 400 handlers/rodada, 3.200 no total (inclui 800 de aquecimento), zero
falhas; 10.400 sucessos persistidos por rodada. 108 planos de leitura com SQL/parâmetros
e estrutura resumida iguais; a coorte continua sendo varrida inteira. Nenhum DataLoss
JFR reportado. Dez avisos Hikari no shutdown, 481 prelogins SQL Server antes do primeiro
PERF e 12 avisos H2 preservados; G-OBS/encerramento não foram resolvidos.

Baseline de 763 arquivos em `target/parity-normalization-2026-11-18/baseline-source`,
overlay de dois testes registrado; 672 arquivos por braço conferem com as medições.
Dados brutos/JFR/GC/Surefire no mesmo root; 624 artefatos compactos e manifestos em
`docs/reviews/performance/execution-normalization/evidence`. Runner e analisadores
estão concluídos; sessão **55812 encerrada**, todas as rodadas Maven 0. Ajustes de
extração offline registrados; **nenhuma medição repetida**. Não executar clean ou
repetir estas 20 rodadas.

Próximo incremento: protocolo e baseline próprios para dashboard HTTP/polling/SSE
junto ao scheduler, considerando os orçamentos do plano. Carga mista programática
finita não fecha G-JVM/G-DB integral, soak, capacidade, G-OBS ou paridade completa.
As violações antigas continuam válidas; esta mudança não demonstra sua correção.

Preview permanece desligado como no início; ao terminar, zero JVMs de benchmark e
containers ativos. Rancher permanece com a configuração existente. Nenhum commit,
push, deploy, migração, alteração de SQL/índice/driver/GC/heap/pool ou frontend.

## Registro anterior — atribuição das caudas restantes, 18/11/2026

**Diagnóstico concluído; paridade e aceite integral de desempenho continuam abertos.**
Ler o relatório (arquivo local `docs/reviews/performance/execution-residual/README.md`). Nenhum código
de produção alterado: modo opt-in `attribution` no harness, runner e analisadores.
634 arquivos fora de docs/benchmark/CONTINUAR conferem com a baseline.

Nove JVMs terminaram com Maven 0: control-before → attribution → control-after por
PostgreSQL → MySQL → SQL Server. Somente cursor/sem resultados/nome, respectivamente,
mais legacy-page-json, 200 jobs/10.000 execuções, 1/4 clientes. **108 blocos e 10.800
chamadas medidas, zero violações de orçamento ou contagem JDBC.** As três violações
antigas não reapareceram neste ensaio menor; não foram descartadas nem corrigidas.

JFR/analisadores validados: 4.812 eventos de chamada, 42.436 fases, 12 controles de
CPU/espera, endpoint direto, sem DataLoss reportado/falhas de telemetria. Uma chamada
MySQL/um cliente durou 112,285 ms, com somente 1,374 ms de sobreposição GC; restante
não atribuído. Nenhuma chamada medida instrumentada >200 ms. CPU quantizada em
15,625 ms: não inferir decomposição fina nem cortar CPU para caber no wall time.
SafepointEnd desabilitado; SafepointBegin não cobre a parada inteira.

Normalização apareceu em 516/717 amostras MySQL e 399/708 SQL Server, quatro clientes;
frames inclusivos, não frações de latência. Alocação média: 12,27/26,58/63,67 MB por
chamada nos três filtros. Controles mostram variação: SQL Server instrumentado mais
rápido que ambos; MySQL controle final mais rápido. Não afirmar overhead zero.

Próximo incremento sustentado: **experimento isolado de normalização**, preservando
NFD/Unicode/lowercase ROOT/strip e resultados/cursors. Registrar contraste e baseline
antes da edição; validar equivalência e medir nos quatro bancos conforme o plano.
Não misturar projeção/driver nem prometer corrigir o cursor PostgreSQL com essa mudança.
Para atribuir uma nova cauda, capturá-la no contexto original com melhor resolução de
CPU/escalonamento e cobertura de pausas. Não repetir a carga completa sem hipótese.

Baseline de 762 arquivos e dados completos/JFR/CSV em
`target/parity-execution-residual-2026-11-18`; evidências compactas e manifestos em
`docs/reviews/performance/execution-residual/evidence`. **Não executar mvn clean ou
repetir estas nove rodadas.** Scripts de análise já executados, sem pendência de coleta.

O daemon reiniciou durante o setup do primeiro controle MySQL; o filho continuou.
Handle anexado, exit 0 observado e stdout/stderr recuperados do Surefire, sem repetir
medição. `interruption-recovery.json` registra teste 1/0/0/0, 16 linhas e JFR válido.
Sessões 81528/99262 encerradas. Dois avisos Hikari no shutdown MySQL e 291 prelogins
SQL Server antes da carga preservados; G-OBS continua aberto.

Preview estava desligado e permanece desligado. Ao encerrar, zero JVMs de benchmark
e containers ativos. Rancher Desktop foi iniciado com configuração existente;
IP direto medido 172.19.3.124 é transitório. Nenhum commit/push/deploy/migração.
As suítes funcionais Java/frontend anteriores não foram repetidas neste diagnóstico.

## Registro anterior — revisão e padronização do frontend, 17/11/2026

Por solicitação do usuário, a revisão do frontend teve prioridade sobre a continuação
do diagnóstico de performance. **Revisão concluída:** 60 componentes (35 de domínio e
25 primitivas) e cinco telas, com inventário por arquivo e revisão visual em 1440/768/320 px.
Ler o relatório (arquivo local `docs/reviews/frontend-standardization-2026-11-17/README.md`) e o
[padrão dos componentes](docs/14-development/frontend-component-standard-2026-11.md).

Padronizados controles, painéis, tabelas, formulários, feedback, foco, locale pt-BR,
alvos móveis e movimento reduzido. Corrigidos status cortados em tablet, cor indefinida
de falha, menu de colunas, retorno de foco, JSON inválido e foco da paginação sob resposta
lenta. Rótulos/status completos; IDs longos mantêm valor no DOM, apoio e inspetor.
`LastAttemptDetails` e `ui/progress` foram revisados em fonte e continuam sem consumidor.

Validação final: **36 unitários e 135 cenários Chromium aprovados**, incluindo a referência
congelada; 15 capturas finais; 34 auditorias axe de telas/estados sem violações
automáticas. Respostas pendentes, conflitos, falhas, vazios e teclado exercitados.
Build/Maven aprovados; testes Java pulados no empacotamento. Código Java não alterado.
Smoke real: cinco rotas × três larguras, 25 execuções de demo, lotes 8/8/8/1,
busca/ordem/inspetor, zero erros JS; recursos servidos conferem com o build.
Não declarar certificação de acessibilidade nem validação em outros navegadores.

Prévia atualizada: **http://localhost:8080/mohs-ui/**, PID **42176**, sessão **21002**,
health UP, bind 127.0.0.1, H2 em memória. Processo/JAR em
`target/frontend-standardization-2026-11-17/preview-process.json`.
Conferir a porta ao retomar; os dados de demonstração desaparecem com a JVM.

Baseline desta revisão preservada em `target/frontend-standardization-2026-11-17/baseline`;
manifestos, capturas anteriores/finais e logs no diretório pai. Evidências duráveis em
`docs/reviews/frontend-standardization-2026-11-17/evidence`. Nenhum commit/push/deploy.
Audit de produção sem alertas; cinco alertas preexistentes da cadeia de build documentados.

**O aceite integral de paridade e performance continua aberto.** Quando esse trabalho
for retomado, seguir o diagnóstico anterior abaixo. Não executar `mvn clean`, apagar
baselines/JFR ou repetir as séries concluídas sem a hipótese discriminante já registrada.

## Registro anterior — diagnóstico de Execuções, 17/11/2026

Registro histórico; a revisão de frontend acima tem precedência. O objetivo geral continua sendo a paridade com Concept 01;
**o aceite de desempenho ainda está aberto**. Ler o
relatório do diagnóstico (arquivo local `docs/reviews/performance/execution-tuning/README.md`) antes de continuar.

Foi isolado um efeito do caminho Windows/WSL: em A/B/A/B, localhost teve 63 chamadas >200 ms
em 4.800 medidas; pelo IP direto do WSL, zero em 4.800. O sinal voltou no controle localhost.
Isso não identifica qual encaminhador/pacote/timer produz a espera. No ensaio com observador,
33 SocketReads >200 ms tiveram 633 amostras do backend dentro dos intervalos, todas
idle in transaction/ClientRead; controles positivos PgSleep válidos e nenhum DataLoss reportado.

Seis rodadas diagnósticas e três verificações completas terminaram com Maven 0; sessões
32452, 5808 e 27652 encerradas. Analisadores executados e host/address conferidos nos JFR.
216 blocos novos (PostgreSQL/MySQL/SQL Server) + 72 H2 reaproveitados, contagens JDBC corretas.
**Três violações, todas com quatro clientes:** PostgreSQL cursor/bloco 3, p95 126,946/p99
255,033 ms; MySQL sem resultados/bloco 1, 110,736/126,146; SQL Server nome/bloco 2,
104,579/116,184. Nenhum SocketRead >200 ms registrado na verificação completa, sob threshold
1 ms/throttle 300/s. Os máximos de GC não foram correlacionados a cada chamada nessa rodada;
não atribuir automaticamente as violações a CPU, GC ou rede. 27 planos revisados, SQL idêntico.

**Nenhuma mudança de produção:** 609 arquivos da aplicação/testes/UI/build conferem com a
baseline. Acrescentados harness JFR opt-in e `-HostOverride` ao runner execution-search.ps1,
com ambiente restaurado em finally e teste do caminho de falha aprovado. Não alterados rede,
firewall, banco da aplicação, query, índice, heap, GC ou pool. Nenhum commit/push/deploy.
IP medido 172.19.3.124 é transitório: conferir `wsl.exe -d rancher-desktop -- ip -j -4 addr show eth0`.

Baseline preservada em `target/parity-execution-tuning/baseline-source` (757 arquivos,
22:13:35 -03:00). Dados completos/JFR/CSV no diretório pai; 211 artefatos compactos e manifestos
em `docs/reviews/performance/execution-tuning/evidence`. **Não executar mvn clean nem repetir
as séries concluídas.** Os protocolos e scripts de análise/reprodução estão no relatório.
Errata: environment.txt dos seis diagnósticos diz jobs=1000 pelo default do helper; a fixture
real tem 200. Runner corrigido somente depois da coleta; versão medida preservada.

Próximo passo discriminante: instrumentar os três filtros remanescentes pela rota direta,
correlacionando tempo de CPU da thread, consumo JDBC e pausas por chamada. Depois decidir se
normalização/projeção merece mudança isolada. Não mudar flags/índices nem repetir a carga completa
sem essa hipótese. G-JVM/G-DB integrais, carga mista/capacidade, G-OBS e itens restantes do plano
continuam abertos. Não afirmar que a paridade completa ou o aceite de performance terminou.

Prévia restaurada: **http://localhost:8080/mohs-ui/executions**, PID **47456**, sessão **77622**,
health UP, bind 127.0.0.1, H2 em memória. Mesmo JAR anterior, hash no preview-process.json.
Smoke API/Chromium aprovado com 25 execuções, busca/ordem/lotes/inspetor, desktop/320 px,
sem erros JS. Artefatos preview-* em target/parity-execution-tuning. Conferir processo/porta
ao retomar; dados de demonstração desaparecem ao terminar a JVM. Não há outro benchmark ativo.

## Registro anterior — pesquisa de Execuções, 17/11/2026

Registro histórico; o diagnóstico acima tem precedência.
P16–P18 implementados localmente, com validação funcional e campanha de performance concluídas;
o orçamento de latência **não foi integralmente atendido**:
`ExecutionBrowseQuery`, `ExecutionSlice`, `JdbcExecutionBrowser`, GET `/executions/browse` e UI
com busca normalizada, ASC/DESC, totais/contador de falhas e acumulação de oito. API antiga intacta.
Cursor fixa limite superior/instante, filtro/ordem e digest da coorte; alteração/retenção/expiração
gera 409 e exige atualização explícita. Não mantém conexão entre páginas nem guarda histórico
inteiro como DTOs. O scan cresce com o escopo; o aceite de performance permanece aberto.
Revisão durante validação: a leitura agora faz contagem/digest/página em **uma instrução**,
READ COMMITTED (RCSI já obrigatório em SQL Server), com fetch incremental e materialização
de até oito DTOs. Isso substitui o desenho inicial de duas consultas e evita seus locks de leitura.
O teste concorrente exige commit do writer durante o ResultSet aberto e passou nos quatro bancos,
junto das fronteiras de nanossegundos e da proteção contra estado corrompido.

Baseline anterior à mudança: `target/parity-execution-search/baseline-source`, 748 arquivos,
manifesto SHA-256. Experimento: `docs/reviews/performance/execution-search/experiment.md`.
Não apagar nem sobrescrever esta baseline. Nenhuma migração ou índice foi adicionado.
Validação: reactor com 1.342 testes Java aprovados antes da revisão para uma instrução;
depois dela, os 50 testes afetados passaram (3 API + 28 JDBC nos quatro bancos + 19 REST).
Typecheck/build, 36 unitários frontend e 61 cenários da aplicação no navegador aprovados.
Os 21 de Execuções foram repetidos após o ajuste final de reinício ao voltar a um filtro.
Logs em `target/parity-execution-search`; relatório funcional em
`docs/reviews/frontend-parity/e1a-e4-execution-search/README.md`.

A coleta serial terminou por volta de 21:47, e o pós-processamento terminou. Não reiniciar as
rodadas nem executar `mvn clean`: dados brutos, JFR e baseline ficam em `target/parity-execution-search`.
Relatório: `docs/reviews/performance/execution-search/README.md`. Vinte conjuntos, 192 células,
576 blocos medidos; 480 receberam orçamento. **21 violações: 19 nas leituras novas (15 PostgreSQL,
3 MySQL, 1 SQL Server), duas nas referências.** H2 passou. SQL/empréstimos corretos, sem gatilho
comparativo conjunto nos caminhos legados. Oito rodadas mistas: 3.200 novas conclusões persistidas,
zero FAILED. Isso não aprova integralmente G-JVM/G-DB nem a paridade com Concept 01.

O candidato SQL Server completou medições e oito planos, depois o exportador falhou na lista
`:ids` do plano auxiliar `summaries`. Corrigido o binder do harness para usar o do Spring; execução
somente de planos aprovada e recuperação registrada em `plan-probe-recovery.json`. Erro/status
Maven 1 e oito planos originais preservados. Nenhuma latência repetida, nenhuma mudança de produção.
As sessões 86944, 83350 e 20863 terminaram. Os 76 planos e perfis foram revisados; 609 arquivos
de código conferem com o candidato medido. Overlays do harness estão em manifestos separados.

JFR PostgreSQL: 85 SocketReads de 300.005–315.678 ms nas threads de benchmark, incluindo
aquecimento, com pausa máxima GC 9.380 ms. Há custo de scan/normalização/driver e alocação alta,
especialmente SQL Server. A causa das caudas entre banco/driver/rede ainda não está isolada.
Próxima prioridade: correlacionar latências por chamada com waits do servidor/transporte;
depois avaliar projeção/normalização em experimento próprio. Não mudar flags/índices nem repetir
a mesma série sem hipótese e instrumentação discriminantes. Séries históricas, Capacidade e
demais itens do plano seguem pendentes; não declarar E1a/E4 ou gates integrais concluídos.

### Prévia atual deste incremento

**http://localhost:8080/mohs-ui/executions** — JAR novo, bind 127.0.0.1, H2 em memória, health UP.
PID **50760**, sessão de terminal **72456**; conferir antes de reutilizar. O JAR foi empacotado
após a coleta. Smoke real aprovado: 25 execuções do `example-partner-call`, busca/ordem/lotes de
oito/inspetor, navegador 1440/320 px, sem overflow ou erros JS. Artefatos `preview-*` no relatório
funcional e em `target/parity-execution-search`. SHA-256/processo em `preview-process.json`.
A prévia anterior PID 14108 foi encerrada. Não houve commit, push, deploy externo ou migração
de banco da aplicação. Preservar as alterações locais anteriores.

## Registro anterior — contexto de Execuções, 17/11/2026

**Registro histórico do incremento anterior; a seção no topo tem precedência.** O objetivo segue
sendo a paridade integral com Concept 01; E1a/E4 e os gates integrais continuam parciais.
Não reiniciar o trabalho, não alterar a referência congelada e não desfazer as alterações locais.

O incremento atual implementou **contexto histórico, tabela e inspetor de Execuções**, além da
reconciliação de retry. Ler o relatório funcional (arquivo local `docs/reviews/frontend-parity/e1a-e4-execution-context/README.md`),
o relatório de performance (arquivo local `docs/reviews/performance/execution-context/README.md`) e a
[expansão de schema](docs/06-data/execution-context-expansion.md).

Próximo bloco funcional: busca textual **global**, ordenação/cursor compatíveis, totais consistentes
e acumulação em lotes de oito (P16–P18). Hoje continuam página de vinte e anterior/próxima.
Depois vêm séries históricas, Capacidade e demais itens do plano. Preparar nova baseline da árvore
local antes de alterar backend/persistência e medir novamente os quatro bancos.

Antes de aprovar G-JVM integral, investigar Jobs/MySQL com um cliente (p95 comparativo e variação
de GC/CPU) e a cauda de Jobs/SQL Server. JFR agora demonstra espera em socket no caminho TDS,
inclusive 12 leituras de 300.239–313.642 ms em threads do benchmark candidato. Falta correlacionar
driver, banco e rede. O sinal H2 não reapareceu no par adicional; isso não prova equivalência.
Não esconder os sinais mudando flags ou descartando rodadas.

### Contratos novos

- `Execution.context`/REST: nome **atual** do job, tentativa ativa, elegibilidade de retry, término,
  última conclusão sem erro, vínculo de início e runner/nó históricos. Lista sem diagnóstico,
  com um statement/empréstimo. Construtores anteriores foram preservados.
- Runner/nó entram na admissão existente. `started_context_token` impede atribuir contexto antigo
  a uma admissão posterior escrita por binário anterior. Não é um contrato de rolling upgrade.
- Número **e token de posse** vinculam início/tentativa. Retry ainda não admitido não herda início,
  runner ou duração anterior. Ausência/intervalo negativo não produz duração. Legado é desconhecido.
- `firedAt` é aquisição; `lastAttempt` é a última conclusão; `lastStartedAttempt`, a última admissão.
  A timeline não é um log completo. Admissão não prova que o handler chegou a executar.
- Retry com conflito/resposta perdida consulta novamente a mesma execução. Falha nessa leitura
  bloqueia novo envio até reconciliar o estado; não há repetição automática do POST.
- Três colunas nullable, sem índice/backfill. Bancos existentes precisam de expansão de metadados
  → início → contexto, com writers parados/drenados. Nenhum banco da aplicação foi migrado.

### Verificações e evidências

- **1.311 testes Java**, zero falhas/erros/skips no reactor até o starter.
- **36 unitários frontend**, typecheck/build e **90 cenários Chromium** sem retries automáticos:
  37 referência, 19 shell, 21 Jobs e 13 Execuções.
- Contexto/expansão JDBC nos quatro bancos: interrupção/retomada, reconfiguração de runner,
  retry em outro nó, duplicação, escrita antiga e ausência de admissão.
- **24 rodadas principais/mistas**, 360 células e 936 blocos com limites verificados. Dez violações:
  nove nas referências e uma no candidato misto SQL Server. Contagens SQL corretas. Os 264 blocos
  principais do candidato passaram. Mais duas rodadas H2: 44 células/132 blocos, sem violações.
  Não dizer que toda a campanha de performance foi aprovada.
- 180 planos/scalars, JFR/GC e 9.600 conclusões persistidas na carga mista. Um evento best-effort
  foi descartado; não houve perda de conclusão persistida. G-OBS e gates integrais permanecem abertos.
- A interrupção da conversa encerrou o orquestrador no último controle SQL Server; o teste filho
  terminou. Resultados/GC/JFR foram recuperados e o status do Maven pai não foi capturado:
  ver `interruption-recovery.json`. O pós-processamento terminou após a retomada.
- JAR empacotado e conferido com API real: 27 jobs, `example-partner-call` concluído no runner
  histórico `example-io`, navegador em 1440/320 px, sem erros JavaScript. Não substitui E7.

Artefatos: `target/parity-execution-context/` e `docs/reviews/`. A série e o pós-processamento
terminaram; não reiniciá-los sem necessidade. Preservar os artefatos antes de executar limpeza.
Código central: `ExecutionContext`, `AttemptFinish`, `LeaseStore`, `Dispatcher`, `JdbcHistoryStore`
e delegates; frontend: `ExecutionsTable`, `ExecutionInspector`, `ExecutionsPage`, `executionView`.
Não houve commit, push ou deploy externo. O trabalho das etapas anteriores permanece na árvore.

### Prévia do incremento anterior (encerrada)

**http://localhost:8080/mohs-ui/executions** — Spring Boot, bind em 127.0.0.1, H2 em memória.
API em `/api/mohs/v1/executions`; health `/actuator/health` conferido UP. JVM observada: PID **14108**,
sessão **44290**. Conferir antes de reutilizar IDs; dados somem quando a JVM encerra.
Logs e smoke: `target/parity-execution-context/preview-*`.

JAR: `mohs-demo/target/mohs-demo-0.0.1-SNAPSHOT.jar`.
SHA-256: `E96673BD60EBF54254B9557589D0F8596E4B23195A58F074A42344FF0AE85076`.
O timestamp do JAR é fixado pelo build reproduzível; usar hash/conferência, não a data do arquivo.
Os comandos de build/start e versões de ferramentas do registro anterior continuam aplicáveis,
mas seu PID e suas contagens de testes são históricos. Conferir a porta antes de subir outra JVM.

## Registro anterior — somente histórico de 16/11/2026

Ponto salvo em **16/11/2026**, ao encerrar a sessão para continuar em 17/11/2026.
Workspace: `C:\git\mohs`; branch `main`; HEAD `05d748814ab0e6831f6576eaa5a45d74c87a0128`.

## Onde retomar

O objetivo continua sendo a [paridade integral com o protótipo Concept 01](docs/14-development/frontend-prototype-parity-plan-2026-11.md).
O último incremento concluído é o registro persistente de início de tentativa e a última execução
na tabela/inspetor de Jobs. O usuário pediu para subir o frontend, viu o endereço abaixo e pediu
para salvar o estado. **Não começar tudo novamente nem considerar a paridade integral concluída.**

Próximo bloco: completar o contrato e a tela de **Execuções** em E1a/E4 — modelo de leitura,
runner histórico, filtros e busca globais, ordenação/cursor, contagens/paginação e linha do tempo.
Começar confrontando P15–P18/P23 do plano com `ExecutionsPage`, DTOs REST e consultas de histórico;
definir um incremento verificável antes de editar. Dados ausentes devem continuar explicitamente
desconhecidos, sem derivar início de aquisição ou preencher runner histórico com configuração atual.
Depois vêm séries históricas, Capacidade e os demais itens/gates do plano.

## O que já está implementado

- Referência e estrutura compartilhada (arquivo local `docs/reviews/frontend-parity/e0-e2-shell/README.md`): referência
  congelada, testes de navegador, shell, inspetores, idioma e feedback; E0/E2 ainda parciais.
- Jobs e execução global (arquivo local `docs/reviews/frontend-parity/e2-e4-jobs/README.md`): tabela responsiva,
  filtros internos, ações por linha e modal compartilhado.
- Metadados de negócio (arquivo local `docs/reviews/frontend-parity/e1a-job-metadata/README.md`): descrição e
  responsável atravessam definição, persistência, REST e interface.
- Início de tentativa e última execução (arquivo local `docs/reviews/frontend-parity/e1a-attempt-start/README.md`):
  admissão persistida antes da cadeia de interceptores, após espera no runner e decodificação;
  valida sessão/posse, cancelamento e idempotência. Grava histórico e resumo do job na mesma transação.
  Jobs mostra a última admissão e o número da tentativa, inclusive retries de uma execução antiga.
  Preferências de colunas existentes são preservadas.

Contratos importantes do último incremento:

- `JobSnapshot`/`StoredJob`/`JobResponse.lastExecution` contêm executionId, attemptNumber e startedAt.
  O resumo mantém o máximo de `(startedAt, executionId)` e sobrevive à retenção do histórico.
- `Execution.lastStartedAttempt` e respostas de lista/detalhe representam a última tentativa admitida.
  `lastAttempt` continua sendo a última **concluída**. `firedAt` continua sendo a aquisição atual;
  a interface agora usa esse rótulo. O início admitido pode pertencer a uma tentativa anterior.
- Admissão não prova que o handler chegou a executar: existe intervalo entre commit e chamada.
  Não há backfill inventado a partir de `claimed_at` ou do início sintético de conclusões antigas.
- `LeaseStore.start` só permite invocação ao retornar STARTED. ALREADY_STARTED/FENCED_OUT não invocam.
  Falha da persistência não vira falha de handler. Interrupção tardia é adiada até a janela do handler.
- Construtores antigos dos modelos foram preservados. Implementações externas de `LeaseStore`
  precisam implementar `start`.
- Seis novas colunas nullable, distribuídas em histórico/job, sem índice novo. SQL Server usa
  NVARCHAR(36) com collation binária nos novos IDs/tokens. Bancos existentes precisam da
  [expansão explícita](docs/06-data/attempt-start-expansion.md), após a expansão de metadados.

Arquivos centrais: `mohs-engine/.../Dispatcher.java`, `CancellationSignal.java`, `LeaseStore.java`;
`mohs-store-jdbc/.../JdbcLeaseStore.java`, `JdbcJobStore.java`, `JdbcHistoryStore.java` e delegates;
DTOs em `mohs-api`/`mohs-rest`; frontend em `src/components/JobsTable.tsx`, `src/pages/JobsPage.tsx`,
`src/pages/ExecutionsPage.tsx` e `src/types/api.ts` dentro de `mohs-ui/frontend`.

## Validação já realizada

- **1.293 testes Java**, zero falhas/erros/skips nos resultados finais dos sete módulos. A execução
  completa encontrou VARCHAR nas duas novas colunas SQL Server; após corrigir para NVARCHAR,
  foram repetidos os testes de início/expansão/Unicode e executadas todas as suítes REST/Boot restantes.
  Não descrever isso como um único rerun integral verde. Suítes e contagens estão no relatório.
- **31 testes frontend** e **77 cenários Chromium** aprovados, sem retries automáticos.
  Incluem 37 referências, 19 shell e 21 Jobs/execução; desktop e 320 px.
- Concorrência: worker enfileirado, dois inícios para a mesma posse, token/tentativa errados,
  sessão expirada/revogada, cancelamento vencedor, falha na gravação e interrupção tardia.
  Testes de expansão/restart/conclusão/retry nos quatro bancos.
- Performance do incremento (arquivo local `docs/reviews/performance/attempt-start/README.md`): 17 rodadas, 126
  células agregadas e 234 blocos de leitura/admissão dentro dos limites locais. Baseline congelada,
  candidato e controle; H2, PostgreSQL, MySQL e SQL Server com JFR, GC e planos.
- A admissão acrescenta uma transação, sete statements e um empréstimo. Lista/detalhe continuam
  com um statement/empréstimo, inclusive com os 1.001 resumos preenchidos. MySQL com quatro clientes
  teve p95 de admissão próximo ao limite local de 100 ms. A carga com scheduler ativo tem custo novo.
- O primeiro cenário novo SQL Server mediu todas as células, mas falhou depois na coleta XML do
  relógio escalar. Coletor corrigido e cenário repetido com sucesso; ambas as medições foram preservadas.
- Mantidos GC, heap, pool e índices. A cauda SQL Server de aproximadamente 307–309 ms do experimento
  anterior **continua sem causa identificada**. Os limites desta rodada não encerram essa pendência.
  Avisos de shutdown Hikari e descarte best-effort de eventos constam do relatório; G-OBS/E7 abertos.
- Após o pedido para visualizar, `mvn -q -pl mohs-demo -am package -DskipTests` concluiu com frontend
  incluído. O pacote foi iniciado e conferido em navegador real headless: 27 jobs, coluna Última execução,
  ao menos um início persistido e nenhum erro JavaScript. Esse comando de startup não é nova suíte de testes.

Artefatos brutos locais: `target/parity-attempt-start/` e `target/parity-metadata/`.
Capturas, contagens, hashes, sínteses e planos relevantes estão também em `docs/reviews/`.
Não apagar os artefatos brutos antes de preservar o que for necessário para a investigação pendente.

## Frontend disponível ao encerrar

- **http://localhost:8080/mohs-ui/jobs** — painel atual servido pelo Spring Boot; não é Vite em 5173.
- API: `http://localhost:8080/api/mohs/v1/jobs`; health: `http://localhost:8080/actuator/health`.
- HTTP 200 confirmado no encerramento. Bind local em 127.0.0.1. H2 em memória com 27 jobs de exemplo.
- Processo Java observado: PID 33920, sessão de execução 37748. Esses identificadores são temporários;
  conferir processo/porta novamente amanhã. O serviço foi deixado ligado, sem garantia de sobreviver
  ao encerramento do aplicativo/computador. Os dados de demonstração somem quando a JVM termina.
- Log: `target/local-preview/backend.log`; captura: `target/local-preview/jobs.png`.

Se precisar subir novamente, usar PowerShell no workspace. O JAR atual já contém o frontend;
recompilar apenas se necessário. O build reproduzido foi:

```powershell
Set-Location C:\git\mohs
$env:JAVA_HOME = 'C:\Users\robso\.jdks\temurin-25.0.3'
$env:PATH = "$env:JAVA_HOME\bin;C:\dev\apache-maven-3.9.15\bin;$env:PATH"
mvn -q -pl mohs-demo -am package '-DskipTests'
```

Conferir primeiro se a porta 8080 já responde. Para iniciar, executar em uma sessão de terminal:

```powershell
$previewArgs = @(
  '-Xms128m', '-Xmx512m', '-Dspring.devtools.restart.enabled=false',
  '-jar', 'C:\git\mohs\mohs-demo\target\mohs-demo-0.0.1-SNAPSHOT.jar',
  '--server.address=127.0.0.1', '--server.port=8080', '--mohs.api.enabled=true',
  '--mohs.jdbc.dialect=h2',
  '--spring.datasource.url=jdbc:h2:mem:mohs-preview;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE',
  '--spring.datasource.username=sa', '--spring.datasource.password=',
  '--spring.sql.init.mode=always', '--spring.sql.init.schema-locations=classpath:schema-h2.sql'
)
& 'C:\Users\robso\.jdks\temurin-25.0.3\bin\java.exe' @previewArgs
```

O lançamento separado via Start-Process foi rejeitado pela revisão automática; a execução direta
em sessão gerenciada funcionou. Não há necessidade de serviço Windows ou instalação permanente.

## Preservação do trabalho e próximos cuidados

A árvore contém alterações locais de várias etapas, inclusive anteriores ao último incremento:
build/segurança/CI, documentação e frontend. Há arquivos modificados e novos ainda fora de commit.
Não houve commit, push ou deploy externo nesta sessão. Não usar reset/clean para iniciar a retomada.

Uma cópia local dos arquivos modificados/novos, manifesto SHA-256, status Git e patch dos arquivos
rastreados foi salva em `target/session-checkpoints/2026-11-16-fechamento.zip`. É uma cópia adicional;
o código principal permanece nos caminhos normais do projeto. `mvn clean` pode remover essa cópia e
outros artefatos em target. Não restaurar automaticamente por cima de alterações feitas depois dela.

Antes da próxima alteração, ler este arquivo, o plano e o relatório do último incremento; conferir
`git status`. Para alterações de backend/persistência, o plano exige nova baseline antes da edição,
análise JVM e planos/performance nos quatro bancos. Não confundir carga finita com capacidade de
produção. Não modificar o protótipo congelado para fazer testes passarem.

Ferramentas usadas: Temurin 25.0.3+9, Maven 3.9.15, Node 22.23.5 em
`mohs-ui/target/frontend/v22.23.5/node`, Playwright 1.65.1. Docker/Rancher necessário para os três bancos
externos dos testes. Usar as versões locais do projeto; não fazer atualização de dependências na retomada.

Frase para retomar: **“Leia CONTINUAR.md e continue a paridade pela tela de Execuções.”**
