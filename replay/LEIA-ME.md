# Arena Replay — guia de instalação

O jogador aperta o botão na quadra → a TV Box salva os últimos segundos da câmera daquele lado,
coloca a faixa de patrocinadores e envia o vídeo → o lance aparece no site em **/replay**
(público) ou em **Arena Replay** (área de alunos e responsáveis).

```
Câmera A ─┐                     ┌─► Supabase (Storage + banco) ─► site /replay
Câmera B ─┼─ switch ─ TV Box ───┘
Botões ── placa Arduino ── USB ─┘
```

## O que já está pronto e testado (sem o equipamento real)
- App Android da TV Box (`apk/ArenaReplay.apk`): leitura RTSP H.264/H.265 com senha, testado contra
  câmera simulada; gravação contínua, corte do lance, faixa de patrocínio, envio com fila e nova tentativa.
- Programa da placa dos botões (`firmware/`).
- Banco, regras de acesso e função de recebimento (`supabase/`), com testes automáticos.
- Telas do site: busca pública, área de membros e painel do administrador.

**Ainda não foi testado com as câmeras, a placa e a TV Box reais.** O primeiro teste na quadra
pode exigir ajustes.

## Passo a passo

### 1. Banco (uma vez)
O `supabase/INSTALAR_BANCO.sql` já inclui o replay. Em um banco que já tinha sido instalado
antes do replay, rode só `migrations/20261216000005_replay.sql` e depois
`migrations/20261216000006_replay_storage.sql` no SQL Editor.

### 2. Função de recebimento dos vídeos
```bash
npx supabase functions deploy replay-ingest --project-ref <ref-do-projeto> --no-verify-jwt
```

### 3. Painel do site (administrador → "Replay: câmeras e patrocínio")
1. Cadastre a quadra (ex.: nome "Quadra 1", código "Q1").
2. Clique **Cadastrar TV Box** → baixe o `arena-replay.json`. A chave aparece uma vez só.
3. Cadastre os horários da escolinha (lances desses horários não ficam públicos — proteção de menores, LGPD).
4. Envie os logos dos patrocinadores.

### 4. Arquivo das câmeras
Abra o `arena-replay.json` no computador e preencha o endereço RTSP, usuário e senha de cada câmera.
O endereço de exemplo é o padrão Intelbras/Dahua; outras marcas usam outro caminho
(o manual ou o app da câmera mostra o "endereço RTSP"). A câmera A é um lado da quadra, a B o outro.

### 5. Placa dos botões
A placa atual é um Arduino Nano. Para usar com o Arena Replay ela precisa receber o programa
`firmware/arena_replay_botoes/arena_replay_botoes.ino` (pelo Arduino IDE, placa "Arduino Nano",
processador "ATmega328P (Old Bootloader)" se o envio falhar). Isso apaga o programa da Replay Sports —
confira o contrato antes.

### 6. TV Box
1. Copie `ArenaReplay.apk` e `arena-replay.json` para um pendrive.
2. Na TV Box, instale o APK (permita "fontes desconhecidas" quando pedir).
3. Abra **Arena Replay → Configurações → Importar arquivo** e escolha o `arena-replay.json`.
4. Ligue a placa dos botões na USB e aceite a permissão.
5. Em **Configurações → Aprender botão A/B**, aperte cada botão da quadra para associar ao lado certo.
6. Na tela principal, os botões **Gravar A / Gravar B** fazem um teste sem precisar ir até a quadra.

O app liga sozinho quando a TV Box liga. Ligue a TV Box por cabo de rede, não Wi-Fi.

## Compilar de novo (programador)
```bash
cd replay/android
```
```bash
gradle :app:testDebugUnitTest :app:assembleRelease
```
Requer Android SDK 35 e ffmpeg (para o teste com câmera simulada). O APK é assinado com a
chave de depuração; para distribuir em loja, gere uma chave própria.
