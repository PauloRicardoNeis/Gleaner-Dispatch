// The list of pages: which URL shows which page inside the app frame.
// To add a page: create it under pages/, add a <Route> here, a link in components/frame/TopBar.tsx,
// and its address in the backend's api/SpaForwardController.java.
import { Navigate, Route, Routes } from "react-router";
import { AppFrame } from "./components/frame/AppFrame";
import { BacklogPage } from "./pages/BacklogPage";
import { PlansPage } from "./pages/PlansPage";
import { RunDetailPage } from "./pages/RunDetailPage";
import { RunsPage } from "./pages/RunsPage";
import { SettingsPage } from "./pages/SettingsPage";
import { TodayPage } from "./pages/TodayPage";

export function App() {
  return (
    <Routes>
      <Route element={<AppFrame />}>
        <Route index element={<TodayPage />} />
        <Route path="plans" element={<PlansPage />} />
        <Route path="backlog" element={<BacklogPage />} />
        <Route path="runs" element={<RunsPage />} />
        <Route path="runs/:id" element={<RunDetailPage />} />
        <Route path="settings" element={<SettingsPage />} />
        {/* The old addresses still work. */}
        <Route path="usage" element={<Navigate to="/plans" replace />} />
        <Route path="forecast" element={<Navigate to="/plans" replace />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}
