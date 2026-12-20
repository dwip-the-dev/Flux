import React from 'react';
import ReactDOM from 'react-dom/client';
import { App } from './App';
import './styles/flux.css';

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
);

(window as { __FLUXWEB_BOOTED__?: boolean }).__FLUXWEB_BOOTED__ = true;
