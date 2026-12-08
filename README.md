# AgendAI

Assistente de voz para Android (Kotlin + Jetpack Compose) que adiciona eventos ao Google Agenda em um toque.
Fale algo como **"reunião amanhã às 15h"** e o evento é criado na sua agenda Google.

## Recursos

- **Um toque**: botão de microfone no app ou no **widget da tela inicial**.
- **Português do Brasil**: reconhecimento de voz em pt-BR e interpretação de frases naturais:
  - datas: hoje, amanhã, depois de amanhã, sexta, segunda que vem, dia 15, 20 de dezembro, 05/03, daqui a 3 dias
  - horários: 15h, 15:30, 15h30, às 3 da tarde, meio-dia, 9 e meia, de manhã, à noite
  - duração e intervalos: por 2 horas, por meia hora, das 14h às 16h
  - lembrete: "me avise 30 minutos antes", "com lembrete de 1 hora"
- **Perguntas por voz** quando falta informação: "Qual o horário do seu evento?" e, opcionalmente, "Quanto tempo antes devo te avisar?".
- **Desfazer** logo após adicionar, e lista dos últimos eventos.
- Configurações: agenda de destino, duração padrão, lembrete padrão, perguntas e voz.

## Como o evento chega ao Google Agenda

O app grava no provedor de calendário do Android (`CalendarContract`), no calendário da conta Google já
configurada no aparelho. O próprio Android sincroniza com o Google Agenda. Por isso **não é preciso login,
projeto no Google Cloud nem chave de API**, e funciona offline (sincroniza quando houver internet).

## Como instalar

**Pelo APK pronto:** abra a aba **Actions** do repositório, entre na última execução verde do *Android CI*
na `main` e baixe o artefato `AgendAI-debug-apk`. Descompacte e instale o `app-debug.apk` no celular
(é preciso permitir "instalar apps desconhecidos").

**Pelo Android Studio:** clone o repositório, abra a pasta no Android Studio e rode o módulo `app`.

Requisitos: Android 8.0 (API 26) ou superior, uma conta Google no aparelho e o app Google (para o reconhecimento de voz).

## Usando o widget

Pressione e segure a tela inicial → **Widgets** → **AgendAI** → arraste para a tela. Em 1 célula mostra só o
microfone; aumentando a largura ele mostra também o último evento adicionado.

## Desenvolvimento

- `app/src/main/java/com/agendai/app/parser/EventParser.kt` — interpretação das frases (com testes em `app/src/test`)
- `calendar/CalendarRepository.kt` — gravação no calendário
- `VoiceCaptureActivity.kt` — fluxo de voz (ouvir, perguntar, gravar, desfazer), usado pelo app e pelo widget
- `widget/AgendAIWidget.kt` — widget em Jetpack Glance

```bash
./gradlew testDebugUnitTest   # testes do interpretador
./gradlew assembleDebug       # APK de debug
```

Backlog em [Issues](../../issues); cada tarefa tem sua branch `task/<issue>-<nome>` e um PR.
