import type { MiniAppModule } from '../../platform';
import { PrChecksApp } from './PrChecksApp';

/** P-11: «Seguimiento de PR» (specs/requisitos/prchecks.md). */
const module: MiniAppModule = { Root: PrChecksApp };
export default module;
