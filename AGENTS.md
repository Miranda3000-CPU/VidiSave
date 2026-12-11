# AGENTS.md

Instruções e convenções para agentes de engenharia atuando no repositório **VidiSave**.

## 1. Visão Geral do Projeto
- **Nome do App**: VidiSave (`com.aistudio.vidisave.krmqvx`, `namespace = "com.example"`).
- **Criador**: **Jeiel Miranda** (mantido em destaque na tela `Sobre` / `AboutScreen.kt`).
- **Objetivo**: Aplicativo Android (Kotlin + Jetpack Compose + Material 3) para download de vídeos do Facebook e Instagram em Alta Definição (HD) ou Padrão (SD), com salvamento na galeria (`MediaStore`), barra de progresso em tempo real, notificações em segundo plano, histórico organizado, compartilhamento rápido, reprodução 100% offline (`Media3 ExoPlayer`) e exportação para armazenamento local (`Storage Access Framework`).

## 2. Regras Obrigatórias de Design e Tema
- **Apenas Tema Claro (Sem Modo Escuro)**: Este projeto usa **exclusivamente** tema claro (`VidiSaveTheme` em `ui/theme/Theme.kt`, `Theme.DeviceDefault.Light.NoActionBar` em `res/values/themes.xml` e `SystemBarStyle.light` em `MainActivity.kt`). **Não** introduza `darkColorScheme`, `isSystemInDarkTheme()` ou alternância para modo escuro.
- **Tipografia Local**: As fontes `plus_jakarta_sans.ttf` e `inter.ttf` estão empacotadas em `app/src/main/res/font/`. Nunca utilize Google Downloadable Fonts (`ui-text-google-fonts`).
- **Idioma**: Todo texto visível ao usuário deve estar em Português do Brasil (`res/values/strings.xml`).

## 3. Arquitetura e Estrutura de Arquivos
```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge light, intent ACTION_SEND e deep-links de notificação
├── data/
│   ├── SocialPlatform.kt            # Enums SocialPlatform, DownloadStatus, VideoQuality
│   ├── DownloadedMediaEntity.kt     # Entidade Room de mídias e progresso
│   ├── DownloadedMediaDao.kt        # Consultas Flow e atualizações atômicas de progresso
│   ├── AppDatabase.kt               # Banco Room singleton (vidisave_media.db)
│   ├── UserPreferences.kt           # DataStore (autoSaveToGallery, preferredQuality)
│   └── MediaRepository.kt           # Abstração de dados + limpeza de arquivos locais
├── download/
│   ├── SocialVideoExtractor.kt      # Extrator OkHttp (Relay, progressive_urls, plugins/video.php)
│   ├── WebViewVideoFallback.kt      # Fallback WebView para links JS/share do Facebook e Instagram
│   ├── MediaStorageHelper.kt        # MediaStore Galeria, Exportação SAF, FileProvider e MediaMetadataRetriever
│   ├── NotificationHelper.kt        # Canais de progresso e conclusão de download
│   └── VideoDownloadService.kt      # ForegroundService (dataSync) com progresso em tempo real
└── ui/
    ├── MainViewModel.kt             # StateFlows e ações de UI
    ├── VidiSaveApp.kt               # Navegação adaptativa (NavigationBar / NavigationRail + NavHost)
    ├── components/MediaComponents.kt# Cards de progresso em tempo real e cartões de histórico
    ├── screens/HomeScreen.kt        # Tela principal de download e progresso
    ├── screens/HistoryScreen.kt     # Histórico agrupado por data, busca e filtros
    ├── screens/OfflinePlayerScreen.kt # Player offline com Media3 ExoPlayer
    └── screens/AboutScreen.kt       # Informações do aplicativo e crédito a Jeiel Miranda
```

## 4. Build, Testes e CI/CD (GitHub Actions)
- **Gradle sem Wrapper**: Este repositório não versiona `gradlew` / `gradle-wrapper.jar` na raiz.
  - Localmente / no container: utilize `gradle :app:assembleDebug` ou `gradle :app:testDebugUnitTest --tests "com.example.ExampleUnitTest"` (nunca `./gradlew`).
  - No GitHub Actions (`.github/workflows/android-build.yml`): utiliza `gradle/actions/setup-gradle@v4` com `gradle-version: '9.3.1'` e JDK 21, executando `ExampleUnitTest` para evitar falhas de download do Robolectric em runtime.
- **Keystore de Debug**: `debug.keystore` é ignorado no `.gitignore` e reconstruído a partir do secret GitHub Actions `VIDISAVE_DEBUG_KEYSTORE_BASE64`. A chave deve ser criada uma única vez e reutilizada em todos os builds; nunca gere uma nova chave por execução, pois isso impede a atualização do APK sobre a instalação existente. O alias é `androiddebugkey`, com senha de armazenamento e chave `android`. Preserve os `signingConfigs` de `app/build.gradle.kts`.
- **Variáveis de Ambiente**: Caso `.env` não exista no ambiente de CI, copie `.env.example` para `.env` antes de executar tarefas Gradle (exigido pelo Secrets Gradle Plugin).
- **KSP & Room**: Room usa KSP (`ksp(libs.androidx.room.compiler)`). Não substitua por KAPT.

## 5. Políticas Android & Armazenamento
- **Zero permissões amplas de mídia**: Não adicione `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES` ou `READ_MEDIA_VIDEO`.
  - Salvamento na galeria usa `MediaStore.Video.Media` (`WRITE_EXTERNAL_STORAGE` restrito a `maxSdkVersion="28"`).
  - Exportação para armazenamento local usa `ActivityResultContracts.CreateDocument("video/mp4")` (SAF).
  - Compartilhamento rápido usa `FileProvider` (`${applicationId}.fileprovider` + `res/xml/file_paths.xml`).
- **Foreground Service**: `VideoDownloadService` declara `android:foregroundServiceType="dataSync"` no `AndroidManifest.xml` e respeita `POST_NOTIFICATIONS` no Android 13+.
- **Sem carregamento dinâmico de código**: Proibido baixar `.dex`, `.jar` ou `.so` em tempo de execução.
