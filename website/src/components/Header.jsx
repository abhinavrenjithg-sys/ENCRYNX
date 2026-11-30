import { useEffect, useState } from "react";
import { ArrowRight, Menu, X } from "lucide-react";
import { APK_URL, NAV } from "../content.js";

function Logo() {
  return (
    <a href="#top" className="flex items-center gap-2.5 text-white" aria-label="ENCRYNX home">
      <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" aria-hidden="true">
        <rect x="4" y="10.5" width="16" height="10.5" rx="2.5" />
        <path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
        <circle cx="12" cy="15.5" r="1.4" fill="currentColor" />
      </svg>
      <span className="text-[15px] font-extrabold tracking-[0.18em]">ENCRYNX</span>
    </a>
  );
}

export default function Header() {
  const [open, setOpen] = useState(false);

  useEffect(() => {
    document.body.style.overflow = open ? "hidden" : "";
    const onKey = (e) => e.key === "Escape" && setOpen(false);
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open]);

  return (
    <header className="absolute inset-x-0 top-0 z-30">
      <div className="mx-auto flex h-20 max-w-[1240px] items-center justify-between px-5 sm:px-8">
        <Logo />
        <nav className="hidden items-center gap-10 md:flex" aria-label="Main">
          {NAV.map(([label, href]) => (
            <a key={label} href={href} className="navlink text-[16px] font-medium text-white/85">
              {label}
            </a>
          ))}
        </nav>
        <button
          className="grid h-11 w-11 place-items-center text-white md:hidden"
          aria-label="Open menu"
          aria-expanded={open}
          onClick={() => setOpen(true)}
        >
          <Menu size={24} />
        </button>
      </div>

      {open && (
        <div className="fixed inset-0 z-40 flex flex-col bg-night/[0.97] px-6 backdrop-blur-sm" role="dialog" aria-modal="true" aria-label="Menu">
          <div className="flex h-20 items-center justify-between">
            <span className="text-[15px] font-extrabold tracking-[0.18em]">ENCRYNX</span>
            <button className="grid h-11 w-11 place-items-center" aria-label="Close menu" onClick={() => setOpen(false)}>
              <X size={26} />
            </button>
          </div>
          <nav className="flex flex-1 flex-col justify-center gap-8" aria-label="Mobile">
            {NAV.map(([label, href]) => (
              <a key={label} href={href} onClick={() => setOpen(false)} className="navlink text-3xl font-extrabold tracking-tight">
                {label}
              </a>
            ))}
          </nav>
          <a
            href={APK_URL}
            className="mb-10 inline-flex h-14 items-center justify-center gap-2 rounded-full bg-signal text-sm font-bold uppercase text-night"
          >
            Download APK <ArrowRight size={18} />
          </a>
        </div>
      )}
    </header>
  );
}
