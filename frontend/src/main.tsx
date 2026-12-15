import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router-dom";
import App from "./App";
import "./index.css";
import { AuthProvider } from "./auth/AuthContext";
import { OrganizationProvider } from "./organization/OrganizationContext";
import { InvitationFlowProvider, InvitationTokenCapture } from "./invitation/InvitationFlowContext";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <BrowserRouter>
      <InvitationFlowProvider>
        <InvitationTokenCapture />
        <AuthProvider>
          <OrganizationProvider>
            <App />
          </OrganizationProvider>
        </AuthProvider>
      </InvitationFlowProvider>
    </BrowserRouter>
  </StrictMode>,
);

