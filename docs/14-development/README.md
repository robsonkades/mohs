# 14. Development

Status: Active · Last Reviewed: 2026-12-06 · Source of Truth: Repository

| Document | What it covers |
| --- | --- |
| [local-development.md](local-development.md) | Prerequisites, build, running the demo, the dashboard loop, tests, debugging, common tasks, the end-of-change checklist |
| [contributing.md](contributing.md) | The engineering bar, workflow, commit and code conventions, testing expectations, the architecture rules you cannot break silently |
| [frontend-prototype-parity-plan-2026-11.md](frontend-prototype-parity-plan-2026-11.md) | Plano em português para paridade com o protótipo Concept 01: tuning JVM, quatro bancos, regressão visual, performance web, pacote real, migração/recuperação, falhas e correlação |
| [Padrão de componentes](frontend-component-standard-2026-11.md) | Estrutura compartilhada, idioma da interface, acessibilidade e critérios de revisão |
| [Frontend polish](frontend-polish-2026-11.md) | Visual refinements and verification criteria for the dashboard |
| [Direção visual](frontend-light-design-2026-11.md) | Histórico da adoção do tema claro e da tipografia do painel |
| [Melhorias de uso](frontend-operational-ux-2026-11.md) | Decisões de navegação, feedback e filtros da interface |
| [Testes de navegador](../../mohs-ui/frontend/tests/browser/) | Cenários de navegação, Jobs, Execuções e regressão visual |

## Run the demo

Follow [local development](local-development.md#running-the-demo-application) to build the application and dashboard, start the H2 demo on the loopback interface and open its REST endpoints.

## Three things that will bite you first

1. **Docker must be running** for `mohs-store-jdbc` and `mohs-benchmark`. Without it you get
   `Could not initialize class *TestSupport` — environment, not regression.
2. **`npm ci` fails with `EPERM` while `npm run dev` is running.** Use `-Dskip.frontend=true` for
   backend work; that is precisely why the flag exists.
3. **`io.mohs.rest` cannot see the engine.** If a controller needs new data, add a read method to the
   `Mohs` facade. The reactor enforces it: `mohs-rest` declares only `mohs-api`.
