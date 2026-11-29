import type { MiniAppModule } from '../../platform';
import { WorklogApp } from './WorklogApp';

/** P-11: «Registrar trabajo» (specs/requisitos/worklog.md). */
const module: MiniAppModule = { Root: WorklogApp };
export default module;
