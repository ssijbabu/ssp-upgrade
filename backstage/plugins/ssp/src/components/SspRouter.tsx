import { Route, Routes } from 'react-router-dom';
import { useApi } from '@backstage/core-plugin-api';
import { sspApiRef } from '../api';
import { useNotices } from '../live';
import { ModulePage } from '../modules';
import { HomePage } from './HomePage';
import { ApplicationsPage } from './ApplicationsPage';
import { ApplicationPage } from './ApplicationPage';
import { RequestsPage } from './RequestsPage';
import { ComponentPage } from './ComponentPage';
import { CreatePage, TaskPage, TemplateFormPage } from './CreatePage';
import { CatalogPage, DocsPage, EntityPage, RegisterPage } from './CatalogPages';
import { PlatformKindPage, PlatformPage } from './PlatformPage';

export const SspRouter = () => {
  const api = useApi(sspApiRef);
  // One notice stream for the whole portal: every page refreshes when the hub or Git changes.
  useNotices(signal => api.openNotices(signal));
  return (
  <Routes>
    <Route path="/" element={<HomePage />} />
    <Route path="/applications" element={<ApplicationsPage />} />
    <Route path="/applications/:name/*" element={<ApplicationPage />} />
    <Route path="/applications/:app/components/:name/*" element={<ComponentPage />} />
    <Route path="/create" element={<CreatePage />} />
    <Route path="/create/:namespace/:name" element={<TemplateFormPage />} />
    <Route path="/tasks/:taskId" element={<TaskPage />} />
    <Route path="/catalog" element={<CatalogPage />} />
    <Route path="/catalog/:namespace/:kind/:name/*" element={<EntityPage />} />
    <Route path="/catalog-import" element={<RegisterPage />} />
    <Route path="/apis" element={<CatalogPage kind="API" />} />
    <Route path="/docs" element={<DocsPage />} />
    <Route path="/platform" element={<PlatformPage />} />
    <Route path="/platform/:kind" element={<PlatformKindPage />} />
    <Route path="/requests" element={<RequestsPage />} />
    {/* Pages of enabled modules (slot page@v1): /ssp/builds, /ssp/clusters, ... */}
    <Route path="/:page/*" element={<ModulePage />} />
  </Routes>
  );
};
