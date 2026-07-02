(() => {
    if (window.__koelNativeMedia) return;

    if (typeof window.Notification !== "function") {
        const NoopNotification = function NoopNotification() {
            this.close = () => {};
        };

        NoopNotification.permission = "denied";
        NoopNotification.requestPermission = () => Promise.resolve("denied");

        try {
            Object.defineProperty(window, "Notification", {
                configurable: true,
                writable: true,
                value: NoopNotification
            });
        } catch {
            window.Notification = NoopNotification;
        }
    }

    const selectors = {
        next: [
            '[aria-label="Next"]',
            '[title="Next"]',
            '.next',
            'button.next'
        ],
        previous: [
            '[aria-label="Previous"]',
            '[title="Previous"]',
            '.prev',
            '.previous',
            'button.prev'
        ],
        play: [
            '[aria-label="Play"]',
            '[title="Play"]',
            '.play',
            'button.play'
        ],
        pause: [
            '[aria-label="Pause"]',
            '[title="Pause"]',
            '.pause',
            'button.pause'
        ]
    };

    const clickFirst = (names) =>
        names.some((name) => {
            const el = document.querySelector(name);
            if (!el) return false;
            el.click();
            return true;
        });

    const audio = () => document.querySelector("audio");

    const metadata = () => {
        const media = navigator.mediaSession?.metadata;

        return {
            title: media?.title || document.title || "Koel",
            artist: media?.artist || "",
            album: media?.album || ""
        };
    };

    let lastCachedSrc = null;

    const notifyCache = () => {
        const el = audio();

        if (!el || !window.KoelMediaBridge) {
            return;
        }

        if (!el.currentSrc) {
            return;
        }

        if (el.currentSrc === lastCachedSrc) {
            return;
        }

        lastCachedSrc = el.currentSrc;
        window.KoelMediaBridge.cache(el.currentSrc);
    };

    const report = () => {
        const el = audio();

        if (!el || !window.KoelMediaBridge) return;
        const data = metadata();

        notifyCache();

        data.playing = !el.paused && !el.ended;
        data.position = Number.isFinite(el.currentTime) ? el.currentTime : 0;
        data.duration = Number.isFinite(el.duration) ? el.duration : -1;

        window.KoelMediaBridge.update(JSON.stringify(data));
    };

    const safePlay = (el) => {
        if (!el) return Promise.resolve();

        return el.play().catch((error) => {
            console.error("[Koel native] audio.play() failed", {
                name: error.name,
                message: error.message,
                src: el.currentSrc || el.src,
                readyState: el.readyState,
                networkState: el.networkState
            });

            throw error;
        });
    };

    window.__koelNativeMedia = {
        play: () => {
            const el = audio();

            if (el) {
                safePlay(el);
            } else {
                clickFirst(selectors.play);
            }

            setTimeout(report, 250);
        },

        pause: () => {
            const el = audio();

            if (el) {
                el.pause();
            } else {
                clickFirst(selectors.pause);
            }

            setTimeout(report, 250);
        },

        toggle: () => {
            const el = audio();

            if (el?.paused) {
                safePlay(el);
            } else if (el) {
                el.pause();
            } else if (!clickFirst(selectors.pause)) {
                clickFirst(selectors.play);
            }

            setTimeout(report, 250);
        },

        previous: () => {
            clickFirst(selectors.previous);
            setTimeout(report, 500);
        },

        next: () => {
            clickFirst(selectors.next);
            setTimeout(report, 500);
        },

        report
    };

    const bind = () => {
        const el = audio();

        if (!el || el.__koelNativeBound) return;

        el.__koelNativeBound = true;

        [
            "play",
            "pause",
            "ended",
            "timeupdate",
            "durationchange",
            "loadedmetadata"
        ].forEach((event) => el.addEventListener(event, report));

        el.addEventListener("loadedmetadata", notifyCache);
    };

    setInterval(() => {
        bind();
        report();
    }, 1000);

    bind();
    notifyCache();
    report();
})();
