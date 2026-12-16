/*
 * ARENA REPLAY — firmware da placa dos botões (Arduino Nano / clone CH340)
 *
 * Função: avisar a TV Box, pela porta USB (serial 115200), quando um botão da
 * quadra for apertado. Não é preciso saber em qual pino cada botão está ligado:
 * ao ligar, a placa memoriza o estado "em repouso" de cada entrada e avisa
 * qualquer mudança que dure pelo menos 40 ms (funciona com botão que liga
 * ao GND ou ao +5V).
 *
 * Mensagens enviadas (uma por linha):
 *   ARENA_REPLAY BOTOES v1        -> ao ligar
 *   PRESS <pino>                  -> botão apertado (ex.: PRESS 4, PRESS A0)
 *   PING                          -> a cada 10 s (sinal de vida)
 * Comandos aceitos:
 *   ?                             -> responde com o estado de todas as entradas
 */

const uint8_t PINS[] = {2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, A0, A1, A2, A3, A4, A5};
const uint8_t N = sizeof(PINS);
const unsigned long DEBOUNCE_MS = 40;
const unsigned long COOLDOWN_MS = 2000;   // evita lances duplicados

uint8_t idle[N];
uint8_t changedSince[N];
unsigned long changeStart[N];
unsigned long lastPress[N];
unsigned long lastPing = 0;
unsigned long lastAnyPress = 0;

void printPin(uint8_t p) {
  if (p >= A0) { Serial.print('A'); Serial.print(p - A0); }
  else Serial.print(p);
}

void setup() {
  Serial.begin(115200);
  for (uint8_t i = 0; i < N; i++) pinMode(PINS[i], INPUT_PULLUP);
  delay(200);  // estabiliza
  for (uint8_t i = 0; i < N; i++) {
    idle[i] = digitalRead(PINS[i]);
    changedSince[i] = 0;
    lastPress[i] = 0;
  }
  pinMode(LED_BUILTIN, OUTPUT);
  Serial.println(F("ARENA_REPLAY BOTOES v1"));
}

void loop() {
  unsigned long now = millis();

  for (uint8_t i = 0; i < N; i++) {
    uint8_t v = digitalRead(PINS[i]);
    if (v != idle[i]) {
      if (!changedSince[i]) { changedSince[i] = 1; changeStart[i] = now; }
      else if (changedSince[i] == 1 && now - changeStart[i] >= DEBOUNCE_MS) {
        changedSince[i] = 2;  // já avisado; espera soltar
        if (now - lastPress[i] >= COOLDOWN_MS) {
          lastPress[i] = now;
          lastAnyPress = now;
          Serial.print(F("PRESS "));
          printPin(PINS[i]);
          Serial.println();
          digitalWrite(LED_BUILTIN, HIGH);
        }
      }
    } else {
      changedSince[i] = 0;
    }
  }

  if (now - lastAnyPress > 300) digitalWrite(LED_BUILTIN, LOW);

  if (now - lastPing >= 10000) {
    lastPing = now;
    Serial.println(F("PING"));
  }

  while (Serial.available()) {
    char c = Serial.read();
    if (c == '?') {
      Serial.print(F("STATE"));
      for (uint8_t i = 0; i < N; i++) {
        Serial.print(' '); printPin(PINS[i]); Serial.print('='); Serial.print(digitalRead(PINS[i]));
      }
      Serial.println();
    }
  }
}
