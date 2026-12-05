# Build helpers. Uses the JDK bundled with Android Studio and the default SDK location.
export JAVA_HOME ?= /Applications/Android Studio.app/Contents/jbr/Contents/Home
export ANDROID_HOME ?= $(HOME)/Library/Android/sdk
ADB := $(ANDROID_HOME)/platform-tools/adb
GRADLE := cd android && ./gradlew

.PHONY: test build install logs devices

test:      ## Run unit tests
	$(GRADLE) :app:testDebugUnitTest

build:     ## Build the debug APK
	$(GRADLE) :app:assembleDebug

install:   ## Build and install on the connected phone
	$(GRADLE) :app:installDebug

devices:   ## List connected phones
	"$(ADB)" devices -l

logs:      ## Follow the app's logs
	"$(ADB)" logcat --pid=$$("$(ADB)" shell pidof -s dev.curfew)
