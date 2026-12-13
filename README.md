# Harness — a voice agent for Android

Harness controls your phone by voice. You say what to do, and the agent opens the right app,
taps buttons and types text for you.

**Demo:** https://www.youtube.com/watch?v=Tjbl3_6aHaU

## What you need

- A phone with Android 8.0 or newer.
- An API key for an AI model: Claude or any OpenAI-compatible provider. A ChatGPT or Claude
  subscription does not work here. You need an API key with some balance on it.

## Install

1. Open the [v0.1.0 release page](https://github.com/makhanovable/android-harness/releases/tag/v0.1.0).
2. Download `android_harness_v0_1_0.apk` to your phone.
3. Open the file and tap **Install**.

Android will warn you that the app is from an unknown source. Allow the install for your browser
or file manager when it asks.

**Google Play Protect may block the install.** The app is not from the Play Store and it asks for
the accessibility permission, so Google's protection can stop it or show a warning. If that
happens, it is easier to install the app with Android Studio: see
[Build from source](#build-from-source) below.

The app's screens are in Russian. The Russian button names are given in brackets below.

## Setup: three steps

The setup screen opens the first time you start the app.

### 1. Connect the AI («Подключите ИИ»)

1. Choose a provider: **Claude** or **OpenAI-compatible** («OpenAI-совместимый»).
2. Paste your key into the **API key** field («API-ключ»).
   - Claude: create a key at platform.claude.com, in the API keys section.
   - OpenAI-compatible: also fill in the **API address** field («Адрес API»).
3. The **Model** field («Модель») is already filled in. Change it only if you want another model.
4. Tap **Check and save** («Проверить и сохранить»). The app makes a test request and tells you
   if the key works.

The key is stored on your phone in encrypted form.

### 2. Microphone and notifications («Микрофон и уведомления»)

Tap **Allow** («Разрешить») and accept both system requests.

- The microphone is needed to hear your commands.
- The notification shows that the agent is listening and what it is doing.

### 3. Accessibility («Специальные возможности»)

This permission lets the agent see the screen and tap buttons. It cannot do anything without it.

1. Tap **Open settings** («Открыть настройки»).
2. Find **Harness — голосовой агент** in the list of services.
3. Turn it on and confirm the system warning.
4. Go back to the app.

On some phones the switch is greyed out for apps installed from a file. In that case open
Settings → Apps → Harness, tap the menu in the top right corner, choose
**Allow restricted settings**, and repeat this step.

### Wake word and finish

- In the **Wake word** field («Слово активации») keep «агент» or type your own word.
- When all three steps show «Готово» (done), tap **Готово** at the bottom.

## Your first command

1. On the main screen, turn on the listening switch. A notification «Harness слушает» appears.
2. Say the wake word and a command, for example: «агент, открой калькулятор»
   (agent, open the calculator).
3. Or type the command in the field at the bottom of the screen.

While a command is running, the main screen shows the current step and a stop button.
Finished commands stay in the list below.

## If something does not work

| What you see | What to do |
|---|---|
| «Неверный API-ключ» (wrong API key) | Check that you copied the whole key and picked the right provider |
| «Лимит запросов или закончился баланс» (rate limit or no balance) | Add money to your API account |
| «Служба специальных возможностей выключена» (accessibility service is off) | Repeat step 3. Android sometimes turns the service off after an app update |
| The agent does not react to your voice | Check that the listening switch is on and the microphone is allowed |

## Safety

> **Warning.** In the current build, confirmations are turned off for testing. The agent taps
> buttons like "Transfer" and "Pay" without asking. Do not give it commands that move real money.

Do not ask the agent to enter passwords, PIN codes or SMS codes.

## How it works

1. A background service listens to the microphone and waits for the wake word.
2. The agent reads what is on the screen and sends it to the AI model.
3. The model answers with actions: open an app, tap, type text, scroll, go back, go home.
4. The phone performs them. This repeats until the task is done (30 steps at most).

After a successful command, the agent remembers the steps that worked. For a similar command it
can run the whole chain of steps in one go, so it gets faster.

## Build from source

You need Android Studio. Open the project, connect your phone and press **Run**.

From a terminal you need Java 25. The one bundled with Android Studio works:

```bash
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleDebug
```

To see what the agent is doing from your computer:

```bash
adb logcat -s HarnessAgent HarnessLLM
```

The code is split into layers: `domain`, `data`, `service`, `presentation`, `di`.
Built with Kotlin, Jetpack Compose, Hilt, Room, DataStore, OkHttp and the Anthropic Java SDK.
