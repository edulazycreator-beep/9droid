# Image container kerja untuk 9droid Runner: JDK 17 + Android SDK 35 + Gradle 8.10.2 + Node + Python.
FROM ubuntu:24.04
# LITE=1: image kecil untuk VPS RAM 1 GB (tanpa JDK/Android SDK/Gradle/LibreOffice/Chromium/Whisper).
ARG LITE=0
ENV DEBIAN_FRONTEND=noninteractive LANG=C.UTF-8 TZ=Asia/Jakarta PIP_BREAK_SYSTEM_PACKAGES=1
RUN apt-get update && apt-get install -y --no-install-recommends \
      git curl wget unzip zip xz-utils ca-certificates \
      python3 python3-pip python3-venv build-essential jq ripgrep procps less nano tzdata \
      imagemagick ffmpeg sqlite3 openssh-client gh \
    && rm -rf /var/lib/apt/lists/* \
    && if [ "$LITE" != 1 ]; then apt-get update && apt-get install -y --no-install-recommends openjdk-17-jdk-headless \
         && rm -rf /var/lib/apt/lists/*; fi
# Node.js 22 LTS (paket Ubuntu masih Node 18; banyak alat modern butuh ≥20).
RUN curl -fsSL https://nodejs.org/dist/latest-v22.x/SHASUMS256.txt -o /tmp/sums \
    && NODE_TGZ=$(grep -o 'node-v22[0-9.]*-linux-x64.tar.xz' /tmp/sums | head -1) \
    && curl -fsSL "https://nodejs.org/dist/latest-v22.x/$NODE_TGZ" -o /tmp/node.tar.xz \
    && tar -xJf /tmp/node.tar.xz -C /usr/local --strip-components=1 --exclude CHANGELOG.md --exclude LICENSE --exclude README.md \
    && rm /tmp/node.tar.xz /tmp/sums && node -v && npm -v
ENV ANDROID_HOME=/opt/android-sdk ANDROID_SDK_ROOT=/opt/android-sdk
RUN [ "$LITE" = 1 ] && exit 0; mkdir -p $ANDROID_HOME/cmdline-tools && cd /tmp \
    && curl -fsSL -o tools.zip https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip \
    && unzip -q tools.zip -d $ANDROID_HOME/cmdline-tools && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest \
    && rm tools.zip
ENV PATH=$PATH:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:/opt/android-sdk/build-tools/35.0.0:/opt/gradle/bin
RUN [ "$LITE" = 1 ] && exit 0; yes | sdkmanager --licenses > /dev/null \
    && sdkmanager --install "platform-tools" "platforms;android-35" "build-tools;35.0.0" > /dev/null
RUN [ "$LITE" = 1 ] && exit 0; curl -fsSL -o /tmp/gradle.zip https://services.gradle.org/distributions/gradle-8.10.2-bin.zip \
    && unzip -q /tmp/gradle.zip -d /opt && mv /opt/gradle-8.10.2 /opt/gradle && rm /tmp/gradle.zip
# Pustaka dokumen & data: Word, Excel, PowerPoint, PDF, grafik.
RUN pip install --no-cache-dir python-docx openpyxl python-pptx reportlab matplotlib pandas markdown pillow requests beautifulsoup4 \
    && apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core fonts-noto-core fonts-liberation2 fonts-crosextra-carlito poppler-utils \
    && if [ "$LITE" != 1 ]; then apt-get install -y --no-install-recommends libreoffice-writer-nogui libreoffice-calc-nogui libreoffice-impress-nogui; fi \
    && rm -rf /var/lib/apt/lists/*
# Browser sungguhan (Playwright + Chromium) & transkripsi suara (Whisper di CPU).
RUN [ "$LITE" = 1 ] && exit 0; pip install --no-cache-dir playwright faster-whisper \
    && python3 -m playwright install --with-deps chromium \
    && rm -rf /var/lib/apt/lists/*
# Generator aset: potrace (bitmap → vektor) + fontconfig (font aset untuk render SVG).
RUN apt-get update && apt-get install -y --no-install-recommends potrace fontconfig && rm -rf /var/lib/apt/lists/*
RUN pip install --no-cache-dir fonttools brotli
RUN git config --global user.name "9droid Runner" \
    && git config --global user.email "runner@9droid.local" \
    && git config --global init.defaultBranch main \
    && git config --global --add safe.directory '*'
WORKDIR /work
CMD ["sleep", "infinity"]
