// The list of pages: which URL shows which page inside the app shell.
// To add a page: create it under pages/, add a <Route> here, a link in components/AppShell.tsx,
// and its address in the backend's api/SpaForwardController.java.
import { Navigate, Route, Routes } from "react-router";
import { AppShell } from "./components/AppShell";
import { BacklogPage } from "./pages/BacklogPage";
import { ForecastPage } from "./pages/ForecastPage";
import { RunDetailPage } from "./pages/RunDetailPage";
import { RunsPage } from "./pages/RunsPage";
import { SettingsPage } from "./pages/SettingsPage";
import { UsagePage } from "./pages/UsagePage";

export function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/usage" replace />} />
        <Route path="usage" element={<UsagePage />} />
        <Route path="forecast" element={<ForecastPage />} />
        <Route path="backlog" element={<BacklogPage />} />
        <Route path="runs" element={<RunsPage />} />
        <Route path="runs/:id" element={<RunDetailPage />} />
        <Route path="settings" element={<SettingsPage />} />
        <Route path="*" element={<Navigate to="/usage" replace />} />
      </Route>
    </Routes>
  );
}
