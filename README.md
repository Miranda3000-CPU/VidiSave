# VidiSave

<div align="center">
  <img src="app/src/main/res/drawable/ic_launcher_art.jpg" alt="Logo do VidiSave" width="180">

  <p><strong>Facebook e Instagram em HD, direto no seu dispositivo.</strong></p>

  <p>
    <a href=".github/workflows/android-build.yml">Build Android</a>
    ·
    <a href="#recursos">Recursos</a>
    ·
    <a href="#como-baixar">Como usar</a>
  </p>
</div>

O **VidiSave** é um aplicativo Android para baixar vídeos e publicações do Facebook e do Instagram em Alta Definição (HD) ou Padrão (SD). Os arquivos ficam disponíveis offline, com histórico organizado, reprodução no próprio aplicativo e opções para salvar na galeria ou exportar.

## Recursos

- Download de vídeos do Facebook e do Instagram.
- Escolha entre qualidade HD e SD.
- Acompanhamento do progresso em tempo real.
- Notificações de progresso e conclusão.
- Histórico com busca e filtros por plataforma.
- Reprodução offline com Media3 ExoPlayer.
- Salvamento na galeria com `MediaStore`.
- Exportação para armazenamento local com SAF.
- Compartilhamento rápido de vídeos baixados.
- Tema claro, interface em português e fontes locais.
- Armazenamento local, sem login obrigatório.

## Compatibilidade

- Android 7.0 (API 24) ou superior.
- Alvo configurado para Android 16 (API 36).
- Versão atual do aplicativo: **1.1.0**.

## Como baixar

1. Abra o aplicativo.
2. Cole o link de uma publicação ou vídeo.
3. Escolha a qualidade **HD** ou **SD**.
4. Toque em **Baixar Vídeo**.
5. Use o histórico para assistir offline, compartilhar, salvar na galeria ou exportar.

Também é possível compartilhar um link de texto diretamente para o VidiSave a partir de outro aplicativo.

## Build local

### Pré-requisitos

- JDK 21.
- Gradle 9.3.1 ou compatível.
- Android SDK.

Crie o arquivo de ambiente quando necessário:

```bash
cp .env.example .env
```

Compile o APK de desenvolvimento:

```bash
gradle :app:assembleDebug
```

O APK será gerado em:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Execute os testes unitários:

```bash
gradle :app:testDebugUnitTest
```

> Este projeto não inclui o Gradle Wrapper. Use o Gradle instalado no sistema ou configurado pelo ambiente de CI.

## Integração contínua

A workflow `.github/workflows/android-build.yml` prepara o JDK 21 e o Gradle 9.3.1, cria o arquivo `.env` a partir do exemplo, compila o APK de debug e publica `VidiSave-debug-apk` como artefato do GitHub Actions.

## Tecnologias

- Kotlin.
- Jetpack Compose e Material 3.
- Room e DataStore.
- Media3 ExoPlayer.
- OkHttp.
- WebView como fallback de extração.
- MediaStore e Storage Access Framework.
- Foreground Service com notificações.
- Gradle 9.3.1 e KSP.

## Arquitetura

```text
app/src/main/java/com/example/
├── data/          Banco Room, DataStore e repositório
├── download/      Extração, download, armazenamento e notificações
├── ui/            ViewModel, navegação, telas e componentes
└── MainActivity.kt
```

## Privacidade

Os vídeos, miniaturas e registros do histórico ficam armazenados localmente no dispositivo. O aplicativo não exige login e não envia esses arquivos para servidores externos.

## Sobre o projeto

**Criado por Jeiel Miranda.**

E-mail de contato: [JeielMirand@gmail.com](mailto:JeielMirand@gmail.com)

---

<div align="center">
  VidiSave • Tema claro • Reprodução offline
</div>
