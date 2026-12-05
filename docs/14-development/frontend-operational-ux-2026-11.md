# Melhorias de uso do frontend — novembro de 2026

Esta etapa complementa a direção visual clara de `frontend-light-design-2026-11.md`, preservando os contratos de API e o estilo do painel operacional.

## Implementação

- **Reagendamento:** o formulário guarda a configuração usada como base, preserva o rascunho diante de alterações remotas e bloqueia o envio até recarregar os valores atuais. Confirmações equivalentes ao próprio envio, incluindo durações normalizadas pelo servidor, não geram conflito falso. Esta proteção da interface não substitui controle de versão atômico no backend.
- **Listagens móveis:** abaixo de 640 px, Jobs e Executions apresentam linhas compactas com identidade, estado e horário. Cada registro abre o mesmo painel de detalhes por um botão acessível. Desktop mantém tabelas, colunas e paginação existentes.
- **Preferências:** sidebar e visibilidade de colunas são restauradas por aplicação/API e tabela. Valores antigos ou inválidos são descartados; colunas de identidade permanecem visíveis. Quando a gravação no navegador falha, as preferências continuam disponíveis em memória durante a sessão da página.
- **Visualizações salvas:** filtros rápidos e até oito combinações nomeadas por listagem, com exclusão e desfazer. As combinações ficam em memória até sair do painel ou recarregar a página. Ao abrir o painel, buscas gravadas por versões anteriores são removidas do armazenamento local daquela aplicação. Períodos relativos continuam relativos e períodos personalizados preservam seus instantes absolutos.
- **Atualização e horários:** o rodapé indica a recepção dos dados daquela consulta, diferenciando pausa, falha e resultados anteriores. Períodos personalizados exibem início, fim, offset e fuso após fechar o calendário. Horários nas listas usam elementos `time` e revelam o instante absoluto no título. Os textos relativos continuam acompanhando a passagem do tempo durante a pausa, por um único relógio compartilhado que é suspenso quando a aba fica oculta ou não há consumidores; o horário absoluto da consulta permanece fixo.
- **Busca global:** seis prévias, contagem total e ação para abrir todos os jobs correspondentes, com critérios alinhados à busca da listagem.
- **Teclado:** retorno do foco ao fechar os detalhes e o menu móvel; criação, remoção e restauração de uma visualização mantêm o foco em um controle útil. Clicar fora do menu permite continuar digitando no filtro escolhido.

## Verificações

O build de produção, incluindo TypeScript e Vite, passou. A suíte do frontend passou com **30 testes**, cobrindo contratos anteriores, conflitos de reagendamento, filtros salvos, compatibilidade de IDs em HTTP privado, isolamento de preferências, armazenamento bloqueado/corrompido e ciclo de vida do relógio compartilhado.

A validação no Microsoft Edge confirmou:

- Criação, remoção e restauração de uma visualização, foco visível na visualização recém-criada e digitação no filtro após sair do menu.
- Visibilidade de coluna e navegação lateral preservadas após recarregar a página.
- Busca global com seis prévias para 24 correspondências e navegação para os 24 registros da lista completa.
- Jobs em 390 e 320 px; Executions em 320 px, com identidade, estado e horário legíveis sem rolagem horizontal da lista. Abertura e fechamento dos detalhes de um job em 320 px.
- Período personalizado com início, fim, GMT-3 e America/Sao_Paulo visíveis após fechar o calendário; pausa automática e horário fixo da última consulta no rodapé.
- Passagem do tempo na lista pausada: o mesmo registro avançou de 32 para 44 segundos, mantendo o conjunto consultado e o horário de recepção dos dados.

Os conflitos de reagendamento foram verificados por testes automatizados; não foram feitas mutações de agendas para simular concorrência no navegador. A validação visual não constitui uma auditoria completa de acessibilidade. Não houve commit, push ou publicação nesta etapa.
