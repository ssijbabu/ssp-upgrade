import { StatusBadge } from '../ui';

/** A phase, state or reason of an SSP object, as a coloured status badge. */
export const PhaseChip = ({ phase }: { phase?: string }) => <StatusBadge phase={phase} />;
