// The frame around every page: the top bar with the app name and the navigation links.
// <Outlet /> is where the router puts the current page.
import { NavLink, Outlet } from "react-router";

const NAV_LINKS = [
  { to: "/usage", label: "Usage" },
  { to: "/forecast", label: "Forecast" },
  { to: "/backlog", label: "Backlog" },
  { to: "/runs", label: "Runs" },
  { to: "/settings", label: "Settings" },
];

export function AppShell() {
  return (
    <>
      <header className="topbar">
        <div className="topbar-inner">
          <span className="brand">Gleaner Dispatch</span>
          <nav className="nav" aria-label="Main">
            {NAV_LINKS.map((link) => (
              <NavLink key={link.to} to={link.to} className="nav-link">
                {link.label}
              </NavLink>
            ))}
          </nav>
        </div>
      </header>
      <main className="page">
        <Outlet />
      </main>
    </>
  );
}
