# Paridade: referência e testes de navegador

Execute a partir de `mohs-ui/frontend`:

```sh
npm ci
npx playwright install chromium
npm test
npm run test:browser
```

O Playwright executa `npm run build` e `npm run prototype:build` antes de iniciar o host, evitando verificações sobre bundles desatualizados. O host de testes serve **os bundles de produção** em `127.0.0.1:4179`. Não encaminha chamadas para o backend local. O adaptador `fixtures.ts` converte os dados demonstrativos para os campos realmente presentes no contrato REST atual. Ele é importado apenas pelos testes. Isso verifica o cliente, não a implementação do servidor, idempotência persistida nem a distribuição em JAR.

## Referência congelada

`reference/source.json` registra SHA-256 dos quatro arquivos da especificação e das duas entradas do protótipo, com finais de linha normalizados em LF. O projeto `reference` falha se essas fontes mudarem sem revisão explícita. `reference/win32` contém as capturas obtidas **do protótipo**, nunca da aplicação candidata.

São 37 cenários: as quatro telas em 1440×900, 1920×1080, 1024×900, 768×1024, 390×844 e 320×740; dois inspetores, modal de execução, busca, vazio e toast em desktop/celular; menu móvel em 390 px. O manifesto fixa idioma, fuso, relógio, escala, redução de movimento e versão de Chromium. As fontes locais precisam terminar de carregar antes da captura.

```sh
npm run test:visual
```

O Playwright compara imagens e gera referência, resultado e diferenças no relatório. A tolerância de cor é `0.15`, com **zero pixels divergentes acima desse limiar**; nenhum conteúdo é mascarado. A medida DOM do inspetor admite apenas 0,005 px de arredondamento do navegador. As regras seguem as [comparações visuais](https://playwright.dev/docs/test-snapshots) e o [controle de relógio](https://playwright.dev/docs/clock) do Playwright.

Para uma alteração **aprovada da referência**, revise os arquivos, atualize seus hashes no manifesto e gere capturas com `npx playwright test --project=reference --update-snapshots`. Revise os PNGs antes de aceitá-los. Esse comando não faz parte da CI. Não use a candidata para substituir a referência. Outros sistemas operacionais precisam de sua própria baseline revisada; os PNGs Windows não são um resultado portátil.

## Implementação operacional

O projeto `shell` compara posição e tamanho do título, altura do header e altura da marca com o protótipo. Exercita dez larguras, incluindo os dois lados dos breakpoints 760/761 e 1000/1001. Anexa as capturas do protótipo e da aplicação para revisão lado a lado.

Também cobre navegação móvel/retorno de foco, preferência de navegação recolhida após recarga, busca por teclado, URL profunda com filtros, recarga e Voltar em `UI_BASE`/`API_BASE` personalizados, rodapé fixo do inspetor, aceitação/rejeição de ações, fechamento do toast por teclado dentro do modal e expiração. A execução manual verifica envio de CSRF, chave de idempotência e abertura do ID aceito pelo adaptador.

O projeto `jobs` cobre a tabela e suas ações em seis tamanhos, execução global nas cinco rotas atuais, cancelamento e retorno de foco, busca sem acentos, histórico relacionado com retorno aos filtros, pausa com resposta atrasada, envio manual de job pausado, JSON inválido, perda de resposta com reenvio da mesma intenção, erro 422 com correção, clique duplo, lista vazia, falha de leitura com recuperação e migração/restauração das colunas. Também verifica que uma atualização reordenando os jobs não troca a seleção nem apaga o payload. As capturas de lista, inspetor e modal ficam anexadas ao relatório; são evidências da candidata, não novas referências.

As comparações DOM da estrutura não significam paridade de todas as telas. As tabelas, gráficos, conteúdo dos inspetores e contratos restantes continuam associados às etapas E1–E6 do plano. A suíte `reference` protege a especificação; ela não testa automaticamente a candidata inteira contra esses PNGs.

O projeto `standards` verifica as cinco rotas em 1440, 768 e 320 px, sem overflow ou corte das ações e dos status, com alvos móveis de 44 px. Verifica também os rótulos das tabelas em 761, 1000, 1001 e 1024 px. Executa axe A/AA nas telas e nos estados de menus, calendário, formulários, inspetores, confirmação e gráfico com leituras. Também cobre erros iniciais/de atualização, dados anteriores, vazio, conflito de edição de limite e retorno de foco. Os relatórios axe completos e as capturas ficam anexados a cada cenário. Essa auditoria não substitui testes manuais com tecnologias assistivas.

O relatório HTML fica em `playwright-report/index.html`; capturas e traces ficam em `test-results`. A ação `Frontend parity` executa todos os projetos configurados em Windows e publica ambos os diretórios, inclusive em falhas. A primeira execução remota e a comparação entre a imagem Windows da CI e o ambiente de captura ainda precisam ser observadas.

A Visão geral e Capacidade também são comparadas ao protótipo nos seis tamanhos, com verificação da largura, origem horizontal e trilhas das grades. O teste de carregamento separa o gráfico agregado de 24 intervalos do diagnóstico em tempo real e verifica a consulta por teclado, a persistência do período e as respostas tardias. Em Capacidade há cenários de fila CPU, nó indisponível, lista vazia e seleção de política.

Para conferir o pacote executável com PowerShell 7, execute na raiz do repositório

```powershell
./mohs-ui/frontend/tests/performance/check-packaged-assets.ps1 -ApplicationJar mohs-demo/target/mohs-demo-0.0.1-SNAPSHOT.jar -FrontendDist mohs-ui/frontend/dist
```
