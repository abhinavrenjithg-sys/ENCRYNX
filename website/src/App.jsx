import { ArrowRight } from "lucide-react";
import Header from "./components/Header.jsx";
import Hero from "./components/Hero.jsx";
import { APK_URL, DOCS, FLOW, GITHUB_URL, MODES, SECURITY, STATS, TEAM } from "./content.js";

function Section({ id, eyebrow, title, children }) {
  return (
    <section id={id} className="relative mx-auto max-w-[1240px] px-5 py-20 sm:px-8 sm:py-28">
      <p className="font-jakarta text-[11px] font-bold uppercase tracking-[0.14em] text-signal">{eyebrow}</p>
      <h2 className="mt-3 max-w-[760px] text-[32px] font-extrabold leading-[1.05] tracking-tight sm:text-[44px]">{title}</h2>
      {children}
    </section>
  );
}

function Stats() {
  return (
    <div className="border-y border-white/10">
      <div className="mx-auto grid max-w-[1240px] grid-cols-2 px-5 sm:px-8 lg:grid-cols-4">
        {STATS.map(([n, label], i) => (
          <div
            key={label}
            className={[
              "py-8 sm:py-10",
              i % 2 ? "border-l border-white/10 pl-5 sm:pl-8" : "",
              i === 2 ? "lg:border-l lg:pl-8" : "",
              i > 1 ? "border-t border-white/10 lg:border-t-0" : "",
            ].join(" ")}
          >
            <div className="text-[32px] font-extrabold tracking-tight sm:text-[44px]">{n}</div>
            <div className="mt-1 text-[14px] text-white/60">{label}</div>
          </div>
        ))}
      </div>
    </div>
  );
}

export default function App() {
  return (
    <>
      <Header />
      <main>
        <Hero />
        <Stats />

        <Section
          id="features"
          eyebrow="Three ways to connect"
          title={<>One secure chat, <span className="font-serif font-normal italic text-signal">however</span> you meet.</>}
        >
          <div className="mt-12 grid gap-5 md:grid-cols-3">
            {MODES.map(([title, text], i) => (
              <article key={title} className="liquid-glass flex min-h-[240px] flex-col p-7 sm:p-8">
                <span className="text-[14px] font-medium text-white/50">[ 0{i + 1} ]</span>
                <h3 className="mt-auto pt-10 text-[22px] font-bold">{title}</h3>
                <p className="mt-3 text-[15px] leading-relaxed text-white/70">{text}</p>
              </article>
            ))}
          </div>
        </Section>

        <div className="border-y border-white/10 bg-white/[0.02]">
          <Section id="how" eyebrow="How a message travels" title="From your keyboard to their screen, sealed the whole way.">
            <ol className="mt-12 grid gap-px overflow-hidden rounded-2xl bg-white/10 sm:grid-cols-2 lg:grid-cols-5">
              {FLOW.map(([title, text], i) => (
                <li key={title} className="bg-night p-6 sm:p-7">
                  <div className="grid h-9 w-9 place-items-center rounded-full border border-signal/50 text-[14px] font-bold text-signal">{i + 1}</div>
                  <h3 className="mt-5 text-[17px] font-bold">{title}</h3>
                  <p className="mt-2 text-[14px] leading-relaxed text-white/65">{text}</p>
                </li>
              ))}
            </ol>
          </Section>
        </div>

        <Section id="security" eyebrow="Security" title="Six protections on every single message.">
          <div className="mt-12 grid gap-x-10 gap-y-9 sm:grid-cols-2 lg:grid-cols-3">
            {SECURITY.map(([title, text]) => (
              <div key={title} className="border-t border-white/15 pt-5">
                <h3 className="text-[18px] font-bold text-signal">{title}</h3>
                <p className="mt-2 text-[15px] leading-relaxed text-white/70">{text}</p>
              </div>
            ))}
          </div>
          <p className="mt-12 max-w-[680px] text-[14px] text-white/50">
            ENCRYNX is an academic prototype and has not had an independent security audit. Mesh direct messages do
            not yet have full forward secrecy.
          </p>
        </Section>

        <div className="border-y border-white/10 bg-white/[0.02]">
          <Section id="docs" eyebrow="Documentation" title="Everything is written down.">
            <div className="mt-12 grid gap-5 sm:grid-cols-2">
              {DOCS.map(([title, text, href]) => (
                <a key={title} href={href} className="liquid-glass group flex items-start justify-between gap-6 p-7">
                  <span>
                    <span className="block text-[19px] font-bold transition-colors group-hover:text-signal">{title}</span>
                    <span className="mt-2 block text-[15px] text-white/65">{text}</span>
                  </span>
                  <ArrowRight size={20} className="mt-1 shrink-0 text-signal" />
                </a>
              ))}
            </div>
          </Section>
        </div>

        <Section
          id="team"
          eyebrow="The team"
          title={<>Built at <span className="font-serif font-normal italic">Lovely Professional University</span>.</>}
        >
          <p className="mt-5 max-w-[620px] text-[16px] text-white/65">
            A CAP205 project in Java and Android Studio, from first wireframe to signed release.
          </p>
          <ul className="mt-10 flex flex-wrap gap-3">
            {TEAM.map((name) => (
              <li key={name} className="liquid-glass inline-flex h-12 items-center rounded-full px-6 text-[15px] font-semibold">
                {name}
              </li>
            ))}
          </ul>
        </Section>

        <section className="relative overflow-hidden border-t border-white/10">
          <svg
            className="pointer-events-none absolute left-1/2 top-1/2 h-[360px] w-[900px] max-w-none -translate-x-1/2 -translate-y-1/2"
            viewBox="0 0 900 360"
            aria-hidden="true"
          >
            <ellipse cx="450" cy="180" rx="380" ry="90" fill="#1fae86" opacity="0.22" filter="url(#glow)" />
          </svg>
          <div className="relative mx-auto max-w-[1240px] px-5 py-24 text-center sm:px-8 sm:py-32">
            <h2 className="text-[36px] font-extrabold uppercase leading-none tracking-tight sm:text-[56px]">
              Stay connected off the grid<span className="text-signal">.</span>
            </h2>
            <p className="mx-auto mt-5 max-w-[520px] text-[15px] text-white/65">
              Install the APK on two Android 8.0+ phones, open <b className="text-white">Connect with QR code</b>, and scan.
            </p>
            <a
              href={APK_URL}
              className="mt-9 inline-flex h-12 items-center gap-2 rounded-full bg-signal px-8 text-[13px] font-bold uppercase tracking-wide text-night transition-colors hover:bg-[#7fe0b3]"
            >
              Download APK <ArrowRight size={18} />
            </a>
          </div>
        </section>
      </main>

      <footer className="border-t border-white/10">
        <div className="mx-auto flex max-w-[1240px] flex-col justify-between gap-6 px-5 py-10 text-[14px] text-white/55 sm:flex-row sm:items-center sm:px-8">
          <span className="font-extrabold tracking-[0.18em] text-white">ENCRYNX</span>
          <span>CAP205 project · Lovely Professional University · MIT License</span>
          <a className="navlink" href={GITHUB_URL}>github.com/abhinavrenjithg-sys/ENCRYNX</a>
        </div>
      </footer>
    </>
  );
}
