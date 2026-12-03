# J.A.R.V.I.S pessoal

Assistente falante pessoal: núcleo 3D que reage à voz, voz **Jarvis BR** (ElevenLabs) com efeito robótico,
placar do canal Novel Dark, lugares com distância e tempo até eles, e controle de volume e música no celular.

## Partes

| Pasta | O que é |
|---|---|
| `www/` | A tela (HTML + JS). É a mesma no app Android e na versão web. |
| `android/` | Projeto Android (Capacitor). O plugin `JarvisNativePlugin.java` faz volume, teclas de mídia e tela ligada. |
| `.github/workflows/android.yml` | Compila o APK e o AAB a cada envio e publica em **Releases**. |
| `.github/workflows/pages.yml` | Publica a versão web no GitHub Pages. |

Os dados ficam no Supabase (projeto `jarvis-pessoal`): placar, temas, avisos, lugares, voz (`falar`), rotas (`rota`)
e o conector do Claude (`jarvis-mcp`). Nenhum segredo fica neste repositório: o token do painel é digitado no app,
a chave da ElevenLabs fica nos segredos do Supabase e a chave de assinatura fica nos segredos do GitHub.

## Comandos de voz (versão 0.1)

- "Bom dia" · "placar de hoje" · "próximo tema" · "como está a fila?"
- "Salvar aqui como casa" · "quanto falta até casa?"
- "Aumenta / abaixa o volume" · "volume em 50"
- "Próxima música" · "música anterior" · "pausa a música" · "toca a música"
- "Modo pilotagem"

## Instalar no celular

Abra a página **Releases** deste repositório no celular, baixe o `.apk` mais recente e toque para instalar
(o Android vai pedir para permitir instalação de fontes desconhecidas para o navegador).

## Desenvolver

```bash
npm ci
npm run vendor          # copia three.js e o núcleo do Capacitor para www/vendor
npx cap sync android    # leva a página para o projeto Android
```

Requer Node 24+ (Capacitor 9).
