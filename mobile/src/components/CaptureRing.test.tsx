import { render, screen } from '@testing-library/react-native';
import { CaptureRing } from './CaptureRing';
import type { HexProgress } from '../types';

const CELL = '891ec2a1d23ffff';

const frame = (over: Partial<HexProgress> = {}): HexProgress => ({
  type: 'hexProgress',
  h3: CELL,
  owner: null,
  contested: false,
  progress: { RED: 0, BLUE: 0, GREEN: 0 },
  presence: { RED: 0, BLUE: 0, GREEN: 0 },
  ...over,
});

test('showsTheLeadingTeamAndItsPercentage', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ owner: 'RED', progress: { RED: 0, BLUE: 40, GREEN: 10 } })} />);
  expect(screen.getByText('BLUE leads')).toBeTruthy();
  expect(screen.getByText('40%')).toBeTruthy();
});

test('showsOwnerNoneForAnUnownedHex', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ owner: null })} />);
  expect(screen.getByText('owner: none')).toBeTruthy();
});

test('showsPresenceCountsForThreeTeams', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ presence: { RED: 1, BLUE: 2, GREEN: 3 } })} />);
  expect(screen.getByText('RED 1  BLUE 2  GREEN 3')).toBeTruthy();
});

test('tieGoesToTheAlphabeticallyFirstTeam', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ progress: { RED: 30, BLUE: 30, GREEN: 30 } })} />);
  expect(screen.getByText('BLUE leads')).toBeTruthy();
  expect(screen.queryByText('RED leads')).toBeNull();
  expect(screen.queryByText('GREEN leads')).toBeNull();
});

test('frameForAnotherCellShowsTheStandInAHexLine', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ h3: '891ec2a1d27ffff', progress: { RED: 0, BLUE: 40, GREEN: 0 } })} />);
  expect(screen.getByText('Stand in a hex to capture it')).toBeTruthy();
  expect(screen.queryByText('BLUE leads')).toBeNull();
});

test('nullFrameShowsTheStandInAHexLine', async () => {
  await render(<CaptureRing cell={CELL} frame={null} />);
  expect(screen.getByText('Stand in a hex to capture it')).toBeTruthy();
});

test('zeroProgressLeavesOutTheLeadsLine', async () => {
  await render(<CaptureRing cell={CELL} frame={frame({ owner: 'RED' })} />);
  expect(screen.queryByText(/leads/)).toBeNull();
  expect(screen.getByText('owner: RED')).toBeTruthy();
});
