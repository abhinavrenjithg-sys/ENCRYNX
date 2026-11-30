import { useEffect, useRef } from "react";
import Hls from "hls.js";
import { ArrowRight } from "lucide-react";
import { APK_URL, GITHUB_URL } from "../content.js";

const STREAM = "https://stream.mux.com/tLkHO1qZoaaQOUeVWo8hEBeGQfySP02EPS02BmnNFyXys.m3u8";

function BackgroundVideo() {
  const ref = useRef(null);

  useEffect(() => {
    const video = ref.current;
    if (!video) return undefined;
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) video.autoplay = false;

    let hls;
    if (Hls.isSupported()) {
      // enableWorker: false keeps playback stable in sandboxed environments
      hls = new Hls({ enableWorker: false });
      hls.loadSource(STREAM);
      hls.attachMedia(video);
    } else if (video.canPlayType("application/vnd.apple.mpegurl")) {
      video.src = STREAM; // Safari plays HLS natively
    }
    return () => hls?.destroy();
  }, []);

  return (
    <video
      ref={ref}
      className="absolute inset-0 h-full w-full object-cover opacity-60"
      autoPlay
      muted
      loop
      playsInline
      aria-hidden="true"
    />
  );
}

export default function Hero() {
  return (
    <section id="top" className="relative flex min-h-[100svh] overflow-hidden">
      <div className="absolute inset-0">
        <BackgroundVideo />
        <div className="absolute inset-0 bg-gradient-to-r from-[#070b0a] via-[#070b0a]/70 to-transparent" />
        <div className="absolute inset-0 bg-gradient-to-t from-[#070b0a] via-[#070b0a]/30 to-transparent" />
      </div>

      {/* Grid lines at 25 / 50 / 75% (desktop) */}
      <div className="absolute inset-y-0 left-1/4 hidden w-px bg-white/10 lg:block" />
      <div className="absolute inset-y-0 left-1/2 hidden w-px bg-white/10 lg:block" />
      <div className="absolute inset-y-0 left-3/4 hidden w-px bg-white/10 lg:block" />

      {/* Central glow */}
      <svg
        className="pointer-events-none absolute left-1/2 top-[8%] h-[420px] w-[1100px] max-w-none -translate-x-1/2"
        viewBox="0 0 1100 420"
        aria-hidden="true"
      >
        <defs>
          <filter id="glow" x="-20%" y="-50%" width="140%" height="200%">
            <feGaussianBlur stdDeviation="25" />
          </filter>
          <radialGradient id="glowFill" cx="50%" cy="50%" r="50%">
            <stop offset="0" stopColor="#33d6c8" stopOpacity="0.45" />
            <stop offset="0.6" stopColor="#0f5a45" stopOpacity="0.25" />
            <stop offset="1" stopColor="#070b0a" stopOpacity="0" />
          </radialGradient>
        </defs>
        <ellipse cx="550" cy="210" rx="480" ry="120" fill="url(#glowFill)" filter="url(#glow)" />
      </svg>

      <div className="relative z-10 mx-auto flex w-full max-w-[1240px] flex-col justify-end px-5 pb-16 pt-32 sm:px-8 sm:pb-24">
        {/* Liquid glass card */}
        <div className="liquid-glass flex h-[200px] w-[200px] translate-y-[-50px] flex-col p-5">
          <span className="text-[14px] font-medium text-white/70">[ 2026 ]</span>
          <p className="mt-auto text-[18px] font-semibold leading-tight">
            Built on <span className="font-serif text-[21px] italic text-signal">Industry</span>-Standard Crypto
          </p>
          <p className="mt-2 text-[11px] leading-snug text-white/60">ECDH, AES-256-GCM and ECDSA. No home-made crypto.</p>
        </div>

        <p className="font-jakarta text-[11px] font-bold uppercase tracking-[0.14em] text-signal">
          Zero-Internet Messaging
        </p>
        <h1 className="mt-4 max-w-[900px] text-[40px] font-extrabold uppercase leading-[0.98] tracking-tight sm:text-[56px] lg:text-[72px]">
          Message without a network<span className="text-signal">.</span>
        </h1>
        <p className="mt-6 max-w-[512px] text-[14px] leading-relaxed text-white/70">
          ENCRYNX lets nearby Android phones exchange end-to-end encrypted messages over Bluetooth, with no
          Internet, SIM card or servers. Messages hop phone to phone across a Bluetooth Low Energy mesh, and one QR
          scan proves who you are talking to.
        </p>
        <div className="mt-9 flex flex-wrap items-center gap-4">
          <a
            href={APK_URL}
            className="inline-flex h-12 items-center gap-2 rounded-full bg-signal px-7 text-[13px] font-bold uppercase tracking-wide text-night transition-colors hover:bg-[#7fe0b3]"
          >
            Get Started <ArrowRight size={18} />
          </a>
          <a
            href={GITHUB_URL}
            className="navlink inline-flex h-12 items-center px-2 text-[13px] font-semibold uppercase tracking-wide text-white/80"
          >
            View source on GitHub
          </a>
        </div>
      </div>
    </section>
  );
}
