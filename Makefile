# Build helpers. Uses the JDK bundled with Android Studio and the default SDK location.
export JAVA_HOME ?= /Applications/Android Studio.app/Contents/jbr/Contents/Home
export ANDROID_HOME ?= $(HOME)/Library/Android/sdk
ADB := $(ANDROID_HOME)/platform-tools/adb
GRADLE := cd android && ./gradlew

.PHONY: test cli-test build install release install-release grant cli-install logs devices

test: cli-test   ## Run all unit tests (app and CLI)
	$(GRADLE) :app:testDebugUnitTest

cli-test:  ## Run the laptop CLI's tests
	python3 -I -B -m unittest discover -s cli

cli-install:  ## Put `curfew` on your PATH (Homebrew's bin), and install qrencode for pairing
	command -v qrencode >/dev/null || brew install qrencode
	ln -sf "$(CURDIR)/cli/curfew" "$$(brew --prefix)/bin/curfew"
	@echo "Installed: $$(command -v curfew)"

build:     ## Build the debug APK
	$(GRADLE) :app:assembleDebug

install:   ## Build and install the debug build on the connected phone (for development)
	$(GRADLE) :app:installDebug

release:   ## Build the optimised release APK (android/app/build/outputs/apk/release/)
	$(GRADLE) :app:assembleRelease

install-release:  ## Build and install the release build: the one to use day to day
	$(GRADLE) :app:installRelease

grant:     ## Once per install: let bank mode switch blocking back on by itself
	"$(ADB)" shell pm grant dev.curfew android.permission.WRITE_SECURE_SETTINGS

devices:   ## List connected phones
	"$(ADB)" devices -l

logs:      ## Follow the app's logs
	"$(ADB)" logcat --pid=$$("$(ADB)" shell pidof -s dev.curfew)
