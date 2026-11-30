// Placeholder body for pages that a later slice will build.
interface ComingSoonProps {
  title: string;
  children: string;
}

export function ComingSoon({ title, children }: ComingSoonProps) {
  return (
    <>
      <div className="page-header">
        <h1>{title}</h1>
      </div>
      <section className="card">
        <p className="muted">Coming soon. {children}</p>
      </section>
    </>
  );
}
