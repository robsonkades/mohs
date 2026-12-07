# Padrão dos componentes do frontend

Revisão de 17/11/2026, solicitada antes da retomada do trabalho de performance.
Aplica-se às cinco rotas operacionais. A identidade continua clara, com superfícies
brancas, texto grafite, Geist e azul nas ações. A geometria estrutural de Concept 01
foi preservada; os refinamentos de legibilidade e interação desta revisão não alteram
os arquivos nem as capturas do protótipo congelado.

## Fundação visual

| Elemento | Padrão |
| --- | --- |
| Texto do conteúdo | 13 px; apoio e descrições em 12 px |
| Títulos de painel | 14 px, peso 600 |
| Identificadores e códigos | JetBrains Mono, pelo menos 11 px; valor completo no inspetor |
| Nome em tabelas | Prioridade visual sobre o identificador; 13 px desktop, 12 px celular |
| Estados | Rótulo e ícone, além da cor; mesma paleta em tabelas, métricas e barras |
| Controles | `--control-height`: 36 px; `sm`: 32 px; `lg`: 44 px |
| Alvos no celular | 44 px nos controles operacionais, inclusive ações das tabelas |
| Controles compactos | `xs`: 24 px no desktop para ações auxiliares, como copiar |
| Cantos | Controle: 6 px; painel: 9 px |
| Espaçamento | `PageStack`: 24 px entre seções; `Section`: 12 px dentro da seção |
| Foco | Anel/contorno azul visível, incluindo busca integrada e gráfico |
| Movimento | Respeitar `prefers-reduced-motion`, inclusive nos portais Radix |

Os valores estão em `src/index.css`. `src/workspace.css` mantém a geometria do
workspace e os ajustes dos componentes de domínio. Use tokens semânticos já existentes
para texto, superfície, borda e estado; não introduza nomes de variáveis sem definição.

## Composição

- Páginas usam `PageStack`, `Section`, `Panel` e `PanelFooter`. Cabeçalhos com ações
  empilham em telas estreitas; o rodapé aceita quebra sem cortar os controles.
- Botões usam `Button`, que tem `type="button"` por padrão. Envio de formulário exige
  `type="submit"` explícito. Select nativo usa `workspace-native-select`.
- Paginação incremental mantém o foco durante a consulta. O estado ocupado usa
  `aria-busy`/`aria-disabled` e bloqueio no handler; não remover o foco ao carregar mais.
- Tabelas usam `DataTable`; Jobs e Execuções preservam suas especializações. Colunas
  secundárias podem ficar ocultas em telas estreitas quando seus valores continuam
  disponíveis no inspetor. Identificadores longos truncam visualmente, sem remover o
  valor completo do DOM, do título de apoio e dos detalhes. Rótulos de estado devem
  aparecer completos; a coluna reserva espaço para texto e ícone também no tablet.
- Opções flutuantes usam Popover/DropdownMenu. Fecham com Escape/clique externo e
  restauram o foco. `details` é reservado a conteúdo expansível dentro da página.
- Inspetores usam `Drawer`, com corpo rolável e ações no rodapé. Dados rotulados usam
  `Field` ou uma lista de definição (`dl/dt/dd`). Erros longos podem ser rolados pelo teclado.
- A execução manual continua centralizada em `RunJobProvider`/`RunJobDialog`.
  Confirmações usam `ConfirmDialog`; aceitação confirmada usa `ToastProvider`.

## Dados, formulários e mensagens

- Interface e nomes acessíveis em pt-BR, incluindo calendário, carregamento e filtros.
  IDs, enums técnicos exibidos nos detalhes e mensagens recebidas da API preservam
  o conteúdo original. Não traduza identificadores nem altere payloads para apresentação.
- `Spinner` reserva espaço e anuncia carregamento. `ErrorState` substitui uma leitura
  que não chegou; `compact` informa falha de atualização junto aos dados preservados.
  `EmptyState` distingue ausência de conteúdo de ausência de resultados e aceita uma
  ação de recuperação quando houver filtros aplicados.
- `DataFreshness` recebe o timestamp da consulta exibida. Conexão SSE ativa não prova
  que aquela consulta está atualizada. Leituras locais do runner continuam distintas
  das contagens e limites compartilhados pelo cluster.
- `TimeValue` padroniza data relativa, instante absoluto e fuso. Valores numéricos
  seguem pt-BR; estados conhecidos nunca são inventados para campos ausentes.
- Todo campo precisa de rótulo. Erros de validação ficam associados ao campo; JSON
  inválido devolve o foco ao payload. Formulários em envio expõem `aria-busy` e bloqueiam
  edição concorrente. Limites de throughput exibem a configuração e o saldo em modo de consulta.
- Mudanças remotas preservam o rascunho e exigem recarregar os valores antes de aplicar.
  Avisos de duração limitada ao runtime permanecem visíveis; toast não os substitui.

## Verificação

```sh
npm test
npm run typecheck
npm run test:browser
```

`test:browser` compila a aplicação e o protótipo. O projeto `standards` cobre as cinco
rotas em 1440, 768 e 320 px; axe verifica regras A/AA aplicáveis, incluindo WCAG 2.1/2.2.
Há verificações de corte de rótulos nas transições 760/761 e 1000/1001, além de 1024 px.
Há cenários para foco, menus, calendário, gráfico com leituras, erros, dados anteriores,
vazios, validação e conflito de edição. Os testes existentes continuam protegendo
CSRF, idempotência, cursores, preferências, navegação e ações de domínio.

Auditoria automatizada não substitui avaliação manual com tecnologias assistivas.
As evidências da candidata não são referências novas de Concept 01. Não regenerar
os PNGs congelados para acomodar uma mudança na aplicação.

Os [testes de navegador](../../mohs-ui/frontend/tests/browser/) exercitam os componentes no contexto das telas.
