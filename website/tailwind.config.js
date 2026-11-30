/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{js,jsx}"],
  theme: {
    extend: {
      fontFamily: {
        sans: ["Inter", "system-ui", "Arial", "sans-serif"],
        jakarta: ["'Plus Jakarta Sans'", "Inter", "Arial", "sans-serif"],
        serif: ["'Instrument Serif'", "Georgia", "serif"],
      },
      colors: { night: "#070b0a", signal: "#5ed29c" },
    },
  },
  plugins: [],
};
