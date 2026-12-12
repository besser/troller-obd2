# Troller OBD2: protocolo da central SID901

Documentação aberta e cliente de referência do diagnóstico da central de injeção **Siemens VDO SID901** usada no **Troller T4 3.0 diesel** (motor International/MWM NGD 3.0).

A SID901 não responde ao OBD-II genérico (serviço 01). Os dados só saem pelos serviços proprietários do **KWP2000 (ISO 14230) na linha K**. Este repositório reúne o que foi descoberto em testes no carro e um cliente Python para ELM327.

> Projeto independente, sem vínculo com a Troller, a Ford ou a Continental/Siemens VDO. Use por sua conta e risco. O cliente só lê dados: não grava, não apaga falhas e não aciona atuadores.

## Situação

- Conexão, identificação, leitura de falhas e o bloco `21 01`/`21 02` funcionam e foram testados no carro.
- Parte das fórmulas do `21 01` ainda é hipótese (veja a coluna *Confiança*). O próximo passo é capturar a conversa de um scanner profissional com a central e cruzar com os valores que ele mostra.

## Conexão

| Item | Valor |
|---|---|
| Meio físico | linha K (pino 7 do conector OBD), 10400 baud |
| Inicialização | fast init (ISO 14230). Alternativa: 5-baud init no endereço 0x11 ou 0x33 |
| Cabeçalho | `81 11 F1`: formato físico, destino 0x11 (central do motor), origem 0xF1 (testador) |
| Checksum | soma dos bytes mod 256 |
| ELM327 | `ATSP5` + `ATSH8111F1` e depois `10 81`. Foi a forma que funcionou no carro |
| Manter a sessão | `3E` (TesterPresent) a cada ~2 s sem tráfego |

## Serviços usados

| Pedido | Resposta | Uso |
|---|---|---|
| `10 81` | `50 81` | abre a sessão de diagnóstico padrão |
| `1A xx` | `5A xx ...` | identificação (tabela abaixo) |
| `21 01` | `61 01` + 43 bytes | bloco de dados ao vivo |
| `21 02` | `61 02` + 12 bytes | bloco de estados (flags) |
| `18 00 FF 00` | `58 nn [DTC situação]...` | falhas gravadas (`58 00` = nenhuma) |
| `3E` | `7E` | manter a sessão |

- Na varredura de `21 00` a `21 FF` só responderam `01` e `02`. Os IDs `21 90`–`9D` e `21 A0` respondem NRC 0x80, ou seja, existem só em outra sessão de diagnóstico, que não foi explorada.
- O serviço 01 (OBD-II genérico) responde `7F 01 11` (não suportado).

### Identificação (`1A`)

| ID | Conteúdo |
|---|---|
| 90 | VIN (17 caracteres ASCII) |
| 91 | `295549695` |
| 92 | `S122106002Z9` (número Siemens) |
| 93 | `SID901` |
| 94 | `07 0F 69` |
| 80, 95–9F | NRC 0x12 (não suportado) |

## Bloco `21 01`

Os índices contam a partir do 1º byte depois de `61 01`. Os valores `wNN` são palavras de 16 bits little-endian: `bNN | bNN+1 << 8`.

| Campo | Significado | Fórmula | Confiança |
|---|---|---|---|
| w06 | rotação do motor | w / 4 rpm | confirmado (conta-giros) |
| w10 | pedal do acelerador | w / 10 % | forte |
| w26 | pressão do rail | w / 10 bar | forte |
| w00 | fluxo de ar (MAF) | w / 100 kg/h | média |
| w29, w31 | demanda de quantidade/torque (setpoint), w29 ≈ 2 × w31 | — | média |
| b08 | tensão da bateria medida na central | b / 16 V | confirmado (~0,3 V abaixo do borne) |
| b14 | temperatura do líquido de arrefecimento | b − 40 °C | forte |
| b21 | segundos desde a partida (satura em 255) | — | confirmado |
| b33–b40 | 4 palavras perto de 0x8000: correção por cilindro | — | média |
| b41, b42 | desconhecidos | — | — |

Bytes constantes nas capturas: b02–03 (`71 01`), b09, b13 (`03`), b15–16, b18–20 (`51 10 18`), b23–25, b30, b32.

Valores típicos em marcha lenta: 750–810 rpm, ~307 bar no rail e ~62 kg/h de ar. A 3000 rpm: ~573 bar e ~270 kg/h.

## Bloco `21 02`

| Byte | Significado |
|---|---|
| c00 | `03` com o motor funcionando |
| c01 | `01` = pedido do ar-condicionado (botão) |
| c02 | `01` = compressor desengatado (também com o A/C desligado) |
| c06 | `01` = compressor engatado; com o A/C ligado alterna com c02 (embreagem ciclando) |
| c05 | `0x20` = motor parado |

## Cliente Python

`script_py/troller_obd.py` conversa com um ELM327 por Wi-Fi (TCP), serial/Bluetooth clássico (rfcomm) ou BLE.

```sh
cd script_py
pip install -r requirements.txt          # pyserial e bleak, só para serial/BLE
python troller_obd.py --tcp 192.168.0.10:35000
python troller_obd.py --serial /dev/rfcomm0
python troller_obd.py --ble-scan
python troller_obd.py --ble AA:BB:CC:DD:EE:FF --shell   # aceita comandos AT ou hex KWP
python3 -m unittest                                      # testes com um ELM simulado
```

A forma de conexão que funcionou fica salva em `~/.config/troller_obd/method` e é tentada primeiro na próxima vez.

## Biblioteca C++ (`troller_obd`)

C++17 puro, sem Arduino, em `cpp/src`. Serve para ESP32, PC e qualquer outro alvo:

| Arquivo | Conteúdo |
|---|---|
| `kwp.h` | ELM327: formas de conexão, separar linhas e bytes, critério do `10 81`, lista branca de pedidos só de leitura, modo 01 (velocidade) |
| `kline.h` | quadros ISO 14230 para a linha K sem o ELM327: montar, ler, checksum, `7F xx 78` |
| `sid901.h` | `sid901Decode`: blocos `21 01` e `21 02` → `Sid901Live` (rpm, rail, pedal, temperatura...) |
| `dtc.h` | serviço 18: códigos de falha, situação e descrição |

No PlatformIO, as tags `cpp-vX.Y.Z` marcam as versões:

```ini
lib_deps = https://github.com/besser/troller-obd2.git#cpp-v0.1.0
build_unflags = -std=gnu++11
build_flags = -std=gnu++17
```

Testes no PC: `cd cpp && pio test -e native`.

## Biblioteca Kotlin (Android e JVM)

Kotlin/JVM puro, sem dependência do Android, em `kotlin/`. Pacote `br.com.bessersoft.trollerobd.obd`:

| Arquivo | Conteúdo |
|---|---|
| `Elm327.kt` | `Elm327`: conversa com o adaptador por qualquer `ObdTransport` (Bluetooth, BLE, Wi-Fi: o app implementa), conexão nas 3 formas, `3E`, modo escuta (`ATMA`). `Kwp`: constantes, bytes, NRC, bloqueio de serviços que gravam ou acionam |
| `Sid901.kt` | `Sid901.decode`: blocos `21 01` e `21 02` → `Sid901Live` |
| `Dtc.kt` | serviço 18: códigos, situação e descrição |
| `KwpSniff.kt` | interpreta as linhas do `ATMA` (quadros com cabeçalho e checksum) |

Distribuída pelo [JitPack](https://jitpack.io/#besser/troller-obd2) a partir das tags `kotlin-vX.Y.Z`:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

// app/build.gradle.kts
dependencies {
    implementation("com.github.besser:troller-obd2:kotlin-v0.1.0")
}
```

Testes no PC: `cd kotlin && ./gradlew test` (JDK 17 ou mais novo).

## Vetores de teste

A pasta `vectors/` tem quadros reais capturados no carro e os valores esperados de cada campo (`sid901.txt`), mais respostas do serviço 18 e os códigos esperados (`dtc.txt`). As libs C++ e Kotlin leem os mesmos arquivos nos testes. Se uma fórmula mudar numa lib e não na outra, o teste da que ficou para trás falha.

## Contribuições

Capturas de outros Troller (outros anos e versões da central), fórmulas confirmadas com scanner e correções são bem-vindas. Abra uma issue com os bytes crus (`61 01 ...`) e o que o painel ou o scanner mostrava no mesmo momento. Uma captura confirmada vira uma linha nova em `vectors/sid901.txt`. **Apague o VIN** antes de publicar.

## Licença

[MIT](LICENSE)
