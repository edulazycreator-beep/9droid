# Image container kerja untuk 9droid Runner: JDK 17 + Android SDK 35 + Gradle 8.10.2 + Node + Python.
FROM ubuntu:24.04
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=Asia/Jakarta PIP_BREAK_SYSTEM_PACKAGES=1
RUN apt-get update && apt-get install -y --no-install-recommends \
      openjdk-17-jdk-headless git curl wget unzip zip xz-utils ca-certificates \
      python3 python3-pip python3-venv nodejs npm build-essential jq ripgrep procps less nano tzdata \
      imagemagick ffmpeg sqlite3 openssh-client \
    && rm -rf /var/lib/apt/lists/*
ENV ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
RUN mkdir -p $ANDROID_HOME/cmdline-tools && cd /tmp \
    && curl -fsSL -o tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip \
    && unzip -q tools.zip -d $ANDROID_HOME/cmdline-tools && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest \
    && rm tools.zip
ENV PATH=$PATH:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:/opt/android-sdk/build-tools/35.0.0:/opt/gradle/bin
RUN yes | sdkmanager --licenses > /dev/null \
    && sdkmanager --install "platform-tools" "platforms;android-35" "build-tools;35.0.0" > /dev/null
RUN curl -fsSL -o /tmp/gradle.zip https://services.gradle.org/distributions/gradle-8.10.2-bin.zip \
    && unzip -q /tmp/gradle.zip -d /opt && mv /opt/gradle-8.10.2 /opt/gradle && rm /tmp/gradle.zip
# Pustaka dokumen & data: Word, Excel, PowerPoint, PDF, grafik.
RUN pip install --no-cache-dir python-docx openpyxl python-pptx reportlab matplotlib pandas markdown pillow requests beautifulsoup4 \
    && apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core fonts-noto-core && rm -rf /var/lib/apt/lists/*
RUN git config --global user.name "9droid Runner" \
    && git config --global user.email "runner@9droid.local" \
    && git config --global init.defaultBranch main \
    && git config --global --add safe.directory '*'
WORKDIR /work
CMD ["sleep", "infinity"]
