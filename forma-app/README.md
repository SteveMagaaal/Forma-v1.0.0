# FORMA (protótipo completo, Android)

App nativo (Kotlin) que abriga a interface do FORMA em um WebView isolado e local.

## O que já funciona
- Treinos: rotinas editáveis (ordem, imagem da galeria, dia da semana), sessão com séries, RPE/RIR,
  descanso com vibração, recordes e gráficos de progressão (1RM, carga, volume load, séries).
- Alimentação: diário por refeição, metas por dia da semana, macros e kcal sincronizados,
  gasto calórico (GET) e busca online de alimentos (Open Food Facts).
- Passos pelo Health Connect (Mi Fitness, Samsung Health e celular).
- Segurança: bloqueio por biometria ou PIN do aparelho, tela oculta nos apps recentes, WebView sem acesso
  a arquivos, navegação externa bloqueada, só o domínio do Open Food Facts liberado, sem backup automático.
- Backup: exportar e importar arquivo (Google Drive ou onde preferir).
- Ajustes: acessibilidade, tema e cor de destaque.

## Como gerar o APK (GitHub Actions)
1. Crie um repositório novo e envie o conteúdo desta pasta (inclusive `.github`).
2. Aba **Actions** > **Gerar APK** > **Run workflow**.
3. Baixe o artefato **forma-apk**, extraia o `app-debug.apk` e instale no celular.

## Fora deste protótipo (próximas fases)
- Login com Google e nuvem (exigem projeto Firebase e configuração própria).
- IA com pesquisa na web (exige servidor para guardar a chave da API).
