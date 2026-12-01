# Convenience wrappers so you don't have to remember long commands.
# Usage: make build | make install | make run | make logs | make battery
# WATCH=192.168.1.50:41234 make connect   (IP:port from the watch's Wireless debugging screen)

APP_ID   := dev.saswatch
APK      := app/build/outputs/apk/debug/app-debug.apk

.PHONY: build install run logs uninstall devices connect battery clean

build:            ## Compile the debug APK
	./gradlew :app:assembleDebug

install: build    ## Build, then push the APK to the connected watch (-r = replace existing)
	adb install -r $(APK)

run: install      ## Install and launch the app on the watch
	adb shell am start -n $(APP_ID)/.MainActivity

logs:             ## Stream only our app's log lines (Ctrl+C to stop)
	adb logcat -s saswatch

uninstall:
	adb uninstall $(APP_ID)

devices:          ## Which devices does adb currently see?
	adb devices -l

connect:          ## Connect to the watch over Wi-Fi: WATCH=ip:port make connect
	adb connect $(WATCH)

battery:          ## Snapshot of the watch's battery state (baseline for later phases)
	@date
	@adb shell dumpsys battery | grep -E "level|status|temperature|voltage"

clean:
	./gradlew clean
