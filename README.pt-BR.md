<p align="center">
  <img src="docs/assets/icon.png" width="96" height="96" alt="Ícone do OneHZ">
</p>

<h1 align="center">OneHZ</h1>

<p align="center">
  <b>Controle de taxa de atualização para telas Samsung e Xiaomi/Redmi/POCO — somente Shizuku.</b><br>
  Mais fluido ao tocar, mais tranquilo no repouso e mais econômico com a tela desligada.
</p>

[English](README.md) · **Português (Brasil)**

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/licen%C3%A7a-MIT-blue.svg" alt="Licença: MIT"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-12%2B-green.svg" alt="Android 12+"></a>
  <a href="#requisitos"><img src="https://img.shields.io/badge/root-n%C3%A3o%20necess%C3%A1rio-brightgreen.svg" alt="Sem root"></a>
  <a href="PRIVACY.md"><img src="https://img.shields.io/badge/telemetria-nenhuma-brightgreen.svg" alt="Sem telemetria"></a>
  <a href="https://github.com/sponsors/neveSZ"><img src="https://img.shields.io/badge/patrocine-GitHub%20Sponsors-ea4aaa.svg" alt="GitHub Sponsors"></a>
  <a href="https://livepix.gg/onehz"><img src="https://img.shields.io/badge/apoio-LivePix%20Brasil-ff69b4.svg" alt="LivePix Brasil"></a>
</p>

<p align="center">
  <a href="https://f-droid.org/packages/io.github.nevesz.onehz/"><img src="docs/assets/f-droid-badge.png" alt="Disponível no F-Droid" height="64"></a>
  &nbsp;&nbsp;
  <a href="https://shizustore.com/apps/onehz"><img src="docs/assets/shizustore-badge.png" alt="Obter no ShizuStore" height="64"></a>
  &nbsp;&nbsp;
  <a href="https://github.com/neveSZ/onehz/releases/latest"><img src="docs/assets/github-badge.png" alt="Obter no GitHub" height="64"></a>
</p>

<p align="center">
  <a href="fastlane/metadata/android/pt-BR/images/phoneScreenshots/1.png"><img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/1.png" width="230" alt="Tela inicial"></a>
  <a href="fastlane/metadata/android/pt-BR/images/phoneScreenshots/2.png"><img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/2.png" width="230" alt="Tela de perfis"></a>
  <a href="fastlane/metadata/android/pt-BR/images/phoneScreenshots/4.png"><img src="fastlane/metadata/android/pt-BR/images/phoneScreenshots/4.png" width="230" alt="Detalhes do Sono"></a>
</p>

O OneHZ altera a taxa de atualização **exclusivamente pelo Shizuku** — sem root, sem ADB
direto pelo app, sem `WRITE_SECURE_SETTINGS` e **sem AccessibilityService**.

> **Projeto pessoal.** Criei o OneHZ para o meu uso diário. Não ofereço garantia de
> manutenção, mas estou aberto a relatos de bugs e sugestões. Use por sua conta e risco.
> Todas as funcionalidades são gratuitas e de código aberto; doações nunca desbloqueiam
> nada.

---

## Status

| | |
|---|---|
| Versão estável | **1.3.7** |
| Estável anterior | **1.3.6** |
| Aparelhos testados | Samsung Galaxy S25+ (`SM-S936B`), POCO X7 Pro (`2412DPC0AG`) |
| Fabricantes | Samsung, Xiaomi/Redmi/POCO e AOSP/LineageOS com capacidade confirmada |
| Veredito | Tela multi-taxa obrigatória; LTPO **não** é obrigatório |

Builds beta são publicadas como pré-releases e são opcionais; quem está no canal estável
continua no estável. A rota AOSP/LineageOS por capacidade ainda não foi validada em aparelho
físico com essa ROM.

## Requisitos

| Requisito | Detalhe |
|---|---|
| Aparelho | Celular Samsung, Xiaomi/Redmi/POCO (HyperOS/MIUI) ou ROM AOSP/LineageOS com capacidade confirmada (experimental, não testada) |
| Tela | Pelo menos **duas taxas de atualização** (por exemplo 120/90/60/30) |
| Android | **12 (API 31) ou superior** (`minSdk 31`; Android 17 testado) |
| Shizuku | Instalado e em execução |
| Distribuição | APK assinado do GitHub Releases, ShizuStore, F-Droid e Obtainium; fora do Google Play |

## Instalação

1. Instale o Shizuku e inicie-o pela depuração sem fio ou root. O fork testado é o
   [thedjchi `v13.7.0-thedjchi`](https://github.com/thedjchi/Shizuku/tree/v13.7.0-thedjchi).
   O [Shizuku-Next `v14.0.48-next`](https://github.com/rushiranpise/Shizuku-Next/tree/v14.0.48-next)
   também foi testado no S25+.
2. **Recomendado:** instale e atualize pelo [ShizuStore](https://shizustore.com/apps/onehz),
   pelo [F-Droid](https://f-droid.org/pt_BR/packages/io.github.nevesz.onehz/) ou pelo
   [GitHub Releases](https://github.com/neveSZ/onehz/releases/latest). Você também pode adicionar o repositório ao
   [Obtainium](https://obtainium.imranr.dev/).
3. Abra o OneHZ, permita o acesso ao Shizuku e siga a tela de configuração.
4. Ative a chave principal.

Atualizações, desinstalação, canal beta, verificação do APK e comandos de recuperação:
[docs/INSTALL.pt-BR.md](docs/INSTALL.pt-BR.md).

## Funcionalidades

| Recurso | O que faz |
|---|---|
| **Escada de taxa de atualização** | 1 a 5 faixas decrescentes por perfil, com tempo de espera em cada faixa. |
| **Controles rápidos** | Pausa de uma hora, tile nas Configurações Rápidas, notificação com estado (opcionalmente fixada) e atalhos do app. |
| **Regras de ativação** | Proteção de bateria baixa, aquecimento, carregador e janela de horário, cada uma apontando para um perfil salvo. |
| **Alvos por app** | Seguir um perfil, fixar uma taxa ou devolver o controle ao sistema. |
| **Uso** | Terceira aba da barra inferior. Tempo por taxa, AOD, fora do controle, divisão por perfil e tempo por app, tudo local. |
| **Alterações no sistema** | Lista as chaves que o OneHZ pode gravar, mostra os valores originais, restaura tudo e exporta um relatório do painel. |
| **Automação** | Broadcasts explícitos de pausa, retomada, perfil e alternância para ferramentas de automação. |
| **Agenda noturna do AOD** | Janela de brilho somente Samsung dentro da faixa de segurança. |
| **Economia / Equilibrado / Desempenho** | Três perfis gerados conforme a tela na primeira abertura; o ativo é escolhido manualmente. |
| **Economia automática** | Troca para Economia enquanto a economia de bateria do sistema está ligada. Pode ser desligada em **Gerenciar perfis**; cada app pode manter o próprio perfil. |
| **Perfis personalizados** | Criar, editar, renomear e excluir perfis; os base restauram para o padrão do aparelho. |
| **Taxa no AOD** | Sempre a menor taxa exposta pela tela; a chave principal está disponível em todos os aparelhos suportados. |
| **Brilho do AOD** | Somente Samsung, com faixa de segurança e ação de restauração do sistema; nos demais aparelhos a linha aparece desabilitada com explicação. |
| **Sono (Doze forçado)** | Opcional e desligado por padrão. Entra em Doze assim que a tela apaga, com filtros e medições locais. |
| **Perfis por aplicativo** | Apps referenciam um perfil salvo, sem copiar a escada e sem polling. |
| **Modo vídeo** | Piso de taxa por perfil enquanto um vídeo toca, com a opção **Tentar igualar a taxa do vídeo**. As regras de detecção e a lista global de apps forçados abrem em uma folha dedicada, e o card avisa quando nenhuma regra está ativa. |
| **Picture-in-picture** | Detectado pela tarefa fixada; o piso de vídeo continua ativo enquanto a janela está visível. |
| **Backup e restauração** | Exportação/importação JSON versionada de perfis, atribuições, regras de ativação, vídeo, lista global de apps forçados, AOD (incluindo a agenda noturna), configurações do Sono e chave principal. Medições do Sono, a notificação fixa e exceções do Doze não entram. |
| **Pulso de despertar** | Aplica a primeira faixa ao ligar/destravar por cerca de um segundo. |
| **Padrões por dispositivo** | Perfis coerentes em uma instalação nova. |
| **Configuração guiada** | Compatibilidade da tela, Shizuku, bateria/Doze, notificações e um tile opcional nas Configurações Rápidas. |
| **Sem wake locks** | O serviço opcional em primeiro plano não mantém o aparelho acordado. |
| **Diagnóstico** | Log em memória, filtros, ações de teste e relatório copiável. |
| **Aparência** | Temas sistema, claro, escuro e AMOLED. |
| **Notas da versão** | A primeira abertura normal após uma atualização mostra uma vez o diálogo **Novidades** com o changelog atual no idioma do app; também fica disponível em **Ajustes → Sobre o OneHZ**. |
| **Idiomas** | Português (Brasil), inglês, espanhol, alemão, russo, chinês simplificado e indonésio. |

Detalhes, padrões e comportamento: [docs/FEATURES.pt-BR.md](docs/FEATURES.pt-BR.md).

## Ecossistema

| Projeto | Papel no OneHZ | Licença |
|---|---|---|
| [Shizuku API](https://github.com/RikkaApps/Shizuku-API) por RikkaW | Cliente privilegiado embutido | MIT |
| [Shizuku](https://github.com/RikkaApps/Shizuku) por RikkaApps | App externo necessário em execução (não incluído) | Apache-2.0 |
| [Fork do Shizuku](https://github.com/thedjchi/Shizuku/tree/v13.7.0-thedjchi) do thedjchi | App externo usado nos testes (não incluído) | Apache-2.0 |
| [Fork Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next/tree/v14.0.48-next) do rushiranpise | App externo usado nos testes (não incluído) | Apache-2.0 |
| [Adaptive Hz](https://github.com/mahmutaunal/Adaptive-Hz) de Mahmut Alperen Ünal | Partes derivadas no OneHZ | MIT |
| [Obtainium](https://github.com/ImranR98/Obtainium) | Cliente de atualizações opcional (não obrigatório) | GPL-3.0 |
| [Jetpack Compose](https://developer.android.com/jetpack/compose) | Toolkit de interface | Apache-2.0 |

Créditos completos: [CREDITS.md](CREDITS.md) e
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Documentação

| Guia do usuário | Desenvolvimento |
|---|---|
| [Funcionalidades](docs/FEATURES.pt-BR.md) | [Arquitetura](docs/ARCHITECTURE.md) |
| [Instalação e atualização](docs/INSTALL.pt-BR.md) | [Compilação](docs/BUILDING.md) |
| [Compatibilidade](docs/COMPATIBILITY.pt-BR.md) | [Testes](docs/TESTING.md) |
| [Perguntas frequentes](docs/FAQ.pt-BR.md) | [Lançamento](docs/RELEASING.md) |
| [Privacidade](PRIVACY.md) | [Segurança](SECURITY.md) |
| [Créditos](CREDITS.md) | [Backlog](docs/BACKLOG.md) · [Traduções](docs/TRANSLATIONS.md) |

## Privacidade

O OneHZ não tem analytics, propaganda, telemetria, relatório de falhas nem contas. Os
ajustes e o diagnóstico ficam no aparelho. A permissão `INTERNET` é usada somente pela
verificação opcional de atualizações, que fica **desligada por padrão**. Veja
[PRIVACY.md](PRIVACY.md).

## Verificar o APK

Cada release inclui um arquivo `.sha256`. O SHA-256 do certificado de assinatura é:

`D8:E8:24:B2:5F:6B:1D:29:75:BD:72:D6:89:5F:C4:7F:7B:EB:C2:05:78:41:F7:83:3C:25:67:0A:C2:04:F8:0A`

```powershell
apksigner verify --print-certs OneHZ-1.3.7.apk
```

Veja [docs/INSTALL.pt-BR.md#verificar-o-apk](docs/INSTALL.pt-BR.md#verificar-o-apk).

## Apoio

Todas as funcionalidades são gratuitas e de código aberto. Doações são opcionais e nunca
desbloqueiam nada.

- **Fora do Brasil:** [GitHub Sponsors](https://github.com/sponsors/neveSZ) — mensal ou
  única.
- **Brasil:** [LivePix](https://livepix.gg/onehz) — Pix em BRL.

Os dois links também estão no app em **Ajustes → Sobre o OneHZ → Apoiar o OneHZ**. Relatos de bugs e
sugestões são bem-vindos pelo GitHub Issues. Inclua modelo do aparelho, build do
Android/One UI/HyperOS, versão do Shizuku, versão do OneHZ e o relatório de diagnóstico.
Remova dados pessoais antes de publicar.

## Licença e créditos

O OneHZ é distribuído sob a **Licença MIT**. Veja [LICENSE](LICENSE) e a
[tradução não oficial em português](LICENSE.pt-BR.md). Inclui partes derivadas do
Adaptive Hz (MIT, © 2025 Mahmut Alperen Ünal). Componentes de terceiros e assets de
documentação permanecem sob suas próprias licenças; veja
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

- **Autor:** [neveSZ](https://github.com/neveSZ).
- **Auxílio de LLM:** desenvolvido com ajuda de LLMs pelo harness
  [OpenCode](https://opencode.ai), depois revisado e testado pelo autor.
- **Adaptive Hz**, de Mahmut Alperen Ünal (MIT): o OneHZ inclui partes derivadas dele.
- **Shizuku API**, de RikkaW (MIT): embutida no app.
- **App Shizuku**, de RikkaApps (Apache 2.0), e os **forks do thedjchi e do Shizuku-Next**
  (Apache 2.0): instalados separadamente; não incluídos.
- **AndroidX / Jetpack Compose / Kotlin / kotlinx.coroutines** (Apache 2.0).
- **JUnit 4** (somente testes, Eclipse Public License 1.0; não distribuído no app).
- **org.json:json** (somente testes, JSON License; não distribuído no app).
- **Badge do F-Droid** (CC BY-SA 3.0): somente documentação, fora do APK e não coberto pela
  licença MIT; veja [docs/assets/README.md](docs/assets/README.md).
- **Badge do ShizuStore** (GPL-3.0): somente documentação, fora do APK e não coberto
  pela licença MIT; veja [docs/assets/README.md](docs/assets/README.md).
- **Badge do GitHub** (CC BY-SA 3.0): somente documentação, fora do APK e não coberto pela
  licença MIT; veja [docs/assets/README.md](docs/assets/README.md).
- **Gradle Wrapper** (Apache 2.0): somente build, fora do APK.

Nenhum código ou asset de aplicativos de código fechado está incluído.

### Traduções

- **Português (Brasil):** revisado pelo autor.
- **Inglês:** gerado por IA, **não revisado por falante nativo**.
- **Espanhol:** gerado por IA, revisado para consistência, **não revisado por falante
  nativo**.
- **Alemão:** gerado por IA, **não revisado por falante nativo**.
- **Russo:** gerado por IA, **não revisado por falante nativo**.
- **Chinês simplificado:** gerado por IA, **não revisado por falante nativo**.
- **Indonésio:** gerado por IA, **não revisado por falante nativo**.

Correções são bem-vindas. Veja [docs/TRANSLATIONS.md](docs/TRANSLATIONS.md).

## Aviso legal

O OneHZ não é afiliado, endossado ou patrocinado pela Samsung Electronics nem pela
Xiaomi. Samsung, Galaxy e One UI são marcas da Samsung Electronics. Xiaomi, Redmi, POCO,
HyperOS e MIUI são marcas da Xiaomi. Android é uma marca da Google LLC. Use o OneHZ por
sua conta e risco; o software é fornecido “como está”, sem garantia de qualquer tipo.
