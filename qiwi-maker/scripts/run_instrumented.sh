#!/usr/bin/env bash
# Roda os testes instrumentados SEM Gradle: instala os APKs já compilados e usa `am instrument`.
# Uma nova tentativa automática só para falhas de infraestrutura (instalação/adb), nunca para teste vermelho.
set -u
mkdir -p build/screenshots
APP=$(find apks -name 'app-debug.apk' | head -1)
TEST=$(find apks -name 'app-debug-androidTest.apk' | head -1)
[ -f "$APP" ] && [ -f "$TEST" ] || { echo "APKs ausentes"; echo FAIL > instrumented_failed.txt; exit 0; }

adb wait-for-device
for i in 1 2 3; do
  adb install -r -t "$APP" && adb install -r -t "$TEST" && break
  echo "Instalação falhou (tentativa $i); aguardando"; sleep 15
  [ "$i" = 3 ] && { echo FAIL > instrumented_failed.txt; exit 0; }
done

# Retain performance measurements before the optimized-APK smoke test clears logcat.
adb logcat -v time -s QiwiPerf:I ITEST:I '*:S' > build/screenshots/performance.txt &
QIWI_PERF_LOG_PID=$!
trap 'kill "$QIWI_PERF_LOG_PID" 2>/dev/null || true' EXIT
adb shell am instrument -w -r \
  -e fakeMoonraker 10.0.2.2:7125 \
  app.qiwi.q2.debug.test/app.qiwi.q2.android.QiwiTestRunner > build/screenshots/instrument-raw.txt 2>&1
kill "$QIWI_PERF_LOG_PID" 2>/dev/null || true
wait "$QIWI_PERF_LOG_PID" 2>/dev/null || true

# Resumo por teste a partir da saída "-r" do instrument.
python3 - <<'PY'
import re
raw = open("build/screenshots/instrument-raw.txt", errors="replace").read()
out, cls, name, ok, fail, skip = [], None, None, 0, 0, 0
stack, in_stack = [], False
for line in raw.splitlines():
    if line.startswith("INSTRUMENTATION_STATUS: stack="):
        in_stack = True; stack = [line.split("=", 1)[1]]; continue
    if line.startswith("INSTRUMENTATION_"):
        in_stack = False
    elif in_stack:
        if line.strip(): stack.append(line.strip())
        continue
    m = re.match(r"INSTRUMENTATION_STATUS: (class|test)=(.*)", line)
    if m:
        if m.group(1) == "class": cls = m.group(2)
        else: name = m.group(2)
    m = re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
    if m and name:
        code = int(m.group(1))
        if code == 0: out.append(f"ITEST OK {cls} {name}"); ok += 1; name = None
        elif code in (-2, -1):
            out.append(f"ITEST FALHOU {cls} {name}"); fail += 1; name = None
            out.extend("    " + st for st in stack[:30])
        elif code in (-3, -4): out.append(f"ITEST IGNORADO {cls} {name}"); skip += 1; name = None
    if m: stack = []
final = "OK" if ("OK (" in raw and fail == 0) else "FAILURES"
out.append(f"Tests run: {ok + fail + skip}, ok: {ok}, falhas: {fail}, ignorados: {skip} -> {final}")
open("build/screenshots/instrument.txt", "w").write("\n".join(out) + "\n\n" + raw[-6000:])
print("\n".join(out))
if fail or ok == 0:
    print("---- saída bruta do instrument (final) ----")
    print(raw[-4000:])
if final != "OK" or ok == 0:
    open("instrumented_failed.txt", "w").write("FAIL")
PY

adb pull /sdcard/Android/data/app.qiwi.q2.debug/files/screenshots build/screenshots/ || true
# Números de velocidade (FeedSpeedTest) e tempos internos, sempre no resumo do job.
echo "---- VELOCIDADE (FeedSpeedTest / QiwiPerf) ----"
adb logcat -d -s QiwiPerf:V ITEST:V | grep -E "PERF |QiwiPerf" | tail -80 || true
if [ -f instrumented_failed.txt ]; then
  echo "---- crashes (logcat -b crash) ----"; adb logcat -d -b crash | tail -80 || true
  echo "---- crash nativo / processo do app (logcat) ----"; adb logcat -d | grep -E "Fatal signal|DEBUG   :|libc    :|lowmemorykiller|ActivityManager: (Process|Killing) app.qiwi|app.qiwi.q2.debug.*(died|crash)" | tail -60 || true
  echo "---- motivo oficial da saída do processo (ApplicationExitInfo) ----"
  adb shell dumpsys activity exit-info app.qiwi.q2.debug 2>/dev/null | grep -E "timestamp|pid=|reason|status|importance|description|pss|rss" | head -60 || true
  echo "---- memória do sistema ----"; adb shell cat /proc/meminfo | head -5 || true
  echo "---- app / ActivityManager / lmkd (logcat) ----"
  adb logcat -d -v time | grep -iE "app\.qiwi|AndroidRuntime|am_proc_died|am_kill|lmkd|lowmemorykiller: Kill|ANR in|Watchdog|QiwiPerf" | tail -120 || true
  echo "---- fatiador local / WebView (logcat) ----"; adb logcat -d -s QiwiLocalSlicer:V chromium:V | tail -150 || true
fi

# Fumaça do APK otimizado (R8): instala, abre e confere que não houve crash na inicialização.
PERSONAL=$(find apks -name 'app-personal.apk' | head -1)
if [ -f "$PERSONAL" ]; then
  adb logcat -c || true
  if adb install -r "$PERSONAL"; then
    # Tempo de partida a frio medido pelo sistema (emulador: vale só como comparação).
    adb shell am force-stop app.qiwi.q2 || true
    for i in 1 2 3; do
      adb shell am start -W -n app.qiwi.q2/app.qiwi.q2.android.MainActivity 2>&1 | grep -E "ThisTime|TotalTime|WaitTime" | tr '\n' ' ' | sed "s/^/PARTIDA personal #$i: /"; echo
      adb shell am force-stop app.qiwi.q2 || true; sleep 2
    done
    adb shell monkey -p app.qiwi.q2 -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
    sleep 15
    adb exec-out screencap -p > build/screenshots/08_personal_inicio.png || true
    adb logcat -d -b crash > build/screenshots/personal-crash.txt 2>&1 || true
    if grep -q "app.qiwi.q2" build/screenshots/personal-crash.txt || [ -z "$(adb shell pidof app.qiwi.q2 | tr -d '\r')" ]; then
      echo "PERSONAL FALHOU: o APK otimizado fechou ao abrir"; head -60 build/screenshots/personal-crash.txt
      echo FAIL > instrumented_failed.txt
    else
      echo "PERSONAL OK: APK otimizado abriu sem crash"
    fi
  else
    echo "PERSONAL FALHOU: instalação"; echo FAIL > instrumented_failed.txt
  fi
else
  echo "PERSONAL: APK ausente"
fi
adb logcat -d -t 2000 > build/screenshots/logcat.txt || true
exit 0
