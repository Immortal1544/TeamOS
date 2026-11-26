import { LayoutDashboard } from "lucide-react";

function App() {
  return (
    <main className="flex min-h-screen items-center justify-center bg-slate-950 px-6 text-slate-100">
      <section className="max-w-xl text-center">
        <LayoutDashboard className="mx-auto mb-6 h-12 w-12 text-cyan-400" />
        <p className="mb-3 text-sm font-semibold uppercase tracking-[0.3em] text-cyan-400">
          TeamOS
        </p>
        <h1 className="text-4xl font-bold tracking-tight sm:text-5xl">
          The operating system for teams.
        </h1>
        <p className="mt-6 text-lg text-slate-400">
          The frontend foundation is ready for team workspaces, projects, and
          AI-assisted workflows.
        </p>
      </section>
    </main>
  );
}

export default App;

