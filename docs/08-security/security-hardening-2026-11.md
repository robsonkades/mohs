# Correções de segurança — novembro de 2026

Relatório em português · 15/11/2026 · Código e configurações verificados nesta sessão

As correções locais eliminam a execução do build com credenciais de publicação, atualizam as
dependências sinalizadas e acrescentam verificações de regressão e análise contínua. As proteções
autorizadas do ambiente de publicação e das tags também foram aplicadas no GitHub e consultadas
novamente para confirmar sua configuração.

A auditoria inicial analisou o commit `05d748814ab0e6831f6576eaa5a45d74c87a0128` e registrou uma
hipótese no fluxo de publicação, sem comprovar exploração. Este documento registra a implementação
posterior e seus testes; não transforma aquela hipótese em um incidente confirmado. As mudanças
de código ainda estavam na cópia local na data da auditoria. A publicação atual usa as etapas
do workflow e obtém os POMs do commit preparado. O procedimento vigente está no
[guia de publicação](../12-build/modules.md#releasing).

## Correções realizadas

| Área | Mudança e efeito |
| --- | --- |
| Publicação | Três jobs separados: preparação confiável da versão, build com acesso de leitura e assinatura/publicação dos arquivos prontos. O job com segredos não executa Maven, npm ou JARs. |
| Integridade da release | Scripts obtidos da revisão original; SHA de origem fornecido independentemente do build; manifesto com hashes, limites de tamanho e lista exata de 34 arquivos. Os POMs devem coincidir byte a byte com a transformação da fonte confiável. Links e arquivos inesperados são rejeitados antes da assinatura. |
| Maven Central | Upload HTTPS para origem fixa, sem redirecionamento de credenciais; validação com prazo limitado; publicação manual `USER_MANAGED` e release do GitHub em rascunho. |
| Dependências Java | Spring Boot 4.1.2, Jackson BOM 3.1.8 e Tomcat resolvido em 11.0.27. A importação explícita de Jackson precede o BOM do Boot. |
| Frontend | Vite 8.3.8 e atualização do lockfile. Remoção da CLI shadcn desnecessária ao build, preservando o CSS usado e a licença MIT no pacote distribuído. |
| Ferramentas | Node 22.23.5 em diretório separado por versão; cache de downloads npm, sem restaurar instalações antigas de Node/npm. Checksum SHA-256 configurado para a distribuição do Maven. |
| CI | Actions fixadas por SHA, checkout sem persistir credenciais, testes dos scripts de publicação e análise OSV do SBOM Maven resolvido e do lockfile npm. Verificação também semanal e manual. |
| Integração de segurança | Testes da cadeia de segurança da aplicação hospedeira: acesso anônimo, papéis de leitura/operação, CSRF, token vinculado à sessão, proteção contra frames e caminhos personalizados. |
| Documentação | Exemplo de proteção da API/interface atualizado; identidade declarativa `scheduler` esclarecida; orientações de payload, admissão, retenção e mensagens de erro sem segredos. |

Jackson 3.1.8 foi escolhido também pela correção do aviso
[GHSA-m8xf-2cr7-77ph / CVE-2026-110879](https://github.com/FasterXML/jackson-databind/security/advisories/GHSA-m8xf-2cr7-77ph),
que afeta versões até 3.1.7. As correções de Tomcat foram conferidas na
[página oficial de segurança](https://tomcat.apache.org/security-11.html).

## Verificações executadas

| Verificação | Resultado |
| --- | --- |
| OSV sobre o grafo resolvido | 132 componentes Maven e 257 pacotes npm; nenhum aviso encontrado na consulta final. |
| `npm audit` | De 20 dependências afetadas reportadas inicialmente para zero. Essa contagem não representa 20 explorações comprovadas. |
| Backend completo | `mvnw.cmd -B -ntp verify -Dskip.frontend=true -Dgpg.skip=true`: 12 módulos concluídos; 1.257 testes, zero falhas, erros ou testes ignorados. Inclui PostgreSQL, MySQL e SQL Server. |
| Frontend pelo Maven | `verify` aprovado com Node 22.23.5/npm 10.9.9; 11 testes aprovados, TypeScript e Vite compilados; licença shadcn presente no JAR. |
| Scripts de publicação | 20 testes do coletor/validador e 9 do uploader aprovados, incluindo adulteração de POM com hash recalculado, links, arquivos extras, redirecionamentos e falhas da API. |
| Assinatura real descartável | 12 POMs reais preparados; 34 assinaturas GPG, 102 checksums e 170 entradas do ZIP conferidos. Arquivo adulterado rejeitado. Chave de teste e pacotes temporários removidos. |
| Workflows | Actionlint 1.7.12 aprovado; ShellCheck e Pyflakes externos não executados. |
| Alterações locais | `git diff --check` aprovado. O diretório preexistente `docs/reviews/` foi preservado. |

Distribuição dos testes do backend: cron 32, API 97, engine 127, test-kit 57, JDBC 659,
REST 124, starter 159 e demo 2. Os oito novos casos de integração de segurança fazem parte dos
159 testes do starter. A suíte completa concluiu em 8 minutos e 46 segundos, sem interrupção.
Uma espera prolongada na fixture JDBC foi investigada; o teste concluiu normalmente em 105,7
segundos, sem alteração de código, expectativas ou exclusão de casos para obter aprovação.

Os testes de publicação usaram arquivos descartáveis, credenciais fictícias e respostas HTTP
simuladas. O teste GPG usou uma chave gerada exclusivamente para ele, protegida por senha.
Nenhuma credencial real de publicação foi usada e nenhum artefato foi enviado ao Maven Central.

Evidências locais, geradas sob `target/` e não versionadas:

- `target/bom.json` e `target/security-hardening/resolved-osv-after.json`;
- `target/security-hardening/npm-audit-before.json` e `npm-audit-after.json`;
- `target/security-hardening/ui-maven-after.log` e `backend-verify.log`;
- `target/security-hardening/release-smoke.json` e `release-smoke.py`;
- `target/security-hardening/github-protections-verified.json`.

## Proteções aplicadas no GitHub

O ambiente [`release`](https://github.com/robsonkades/mohs/settings/environments) foi criado com
`robsonkades` como aprovador obrigatório e uma única política de origem: a branch `main`.
A aprovação pelo próprio autor da execução permanece permitida, para que o mantenedor possa
iniciar e aprovar uma release. A configuração foi conferida pela API após sua criação.

A regra [Immutable release tags](https://github.com/robsonkades/mohs/rules/27339521) está ativa para
`refs/tags/v*`, bloqueia atualização e exclusão e não contém atores com bypass. A criação de novas
tags continua permitida. Não foi feito push experimental para testar o bloqueio.

As políticas seguem as APIs oficiais de
[ambientes](https://docs.github.com/en/rest/deployments/environments),
[restrição de branches](https://docs.github.com/en/rest/deployments/branch-policies) e
[rulesets](https://docs.github.com/en/rest/repos/rules).

## Limites e pendências de operação

- O ambiente `release` e o repositório não tinham secrets cadastrados na consulta realizada.
  Antes de publicar, cadastrar `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`, `MAVEN_GPG_PRIVATE_KEY`
  e `MAVEN_GPG_PASSPHRASE` diretamente no ambiente protegido; verificar a conta/namespace e a
  chave pública no Maven Central. Valores privados não foram solicitados nem inferidos.
- A proteção da branch `main` por revisão obrigatória de PR não foi configurada. Ela precisa
  ser conciliada com a autoridade mínima do job que prepara e envia a versão. As proteções
  remotas aplicadas aqui são as do ambiente e das tags explicitamente autorizadas.
- O scanner cobre dependências Maven de produção/teste e o lockfile npm, incluindo ferramentas
  do frontend; não inventaria todas as dependências internas dos plugins Maven. Um resultado
  limpo só informa ausência de avisos encontrados naquele momento, não ausência de defeitos.
- Os testes demonstram uma integração protegida de referência. A aplicação que hospeda Mohs
  continua responsável por autenticação, autorização, TLS, limites de admissão/payload e
  retenção apropriada. Nenhuma implantação de produção foi examinada.
- O isolamento da publicação impede a execução de configuração de build com os segredos de
  publicação; não prova que um compilador ou uma dependência comprometida produziu JARs confiáveis.
  O comportamento completo no GitHub/Central será observado somente na próxima release autorizada.

O procedimento operacional e a recuperação de falhas estão em
[processo de release](../12-build/modules.md#release-process).
