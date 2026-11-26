import AsyncStorage from '@react-native-async-storage/async-storage';
import { loadDeviceSeq, loadPlayer, saveDeviceSeq, savePlayer } from './storage';
import type { Player } from './types';

beforeEach(() => AsyncStorage.clear());

test('deviceSeqDefaultsToZero', async () => {
  expect(await loadDeviceSeq()).toBe(0);
});

test('deviceSeqRoundTrips', async () => {
  await saveDeviceSeq(42);
  expect(await loadDeviceSeq()).toBe(42);
});

test('playerRoundTrips', async () => {
  expect(await loadPlayer()).toBeNull();
  const p: Player = { playerId: 'pl_0417', handle: 'alex', teamId: 'RED' };
  await savePlayer(p);
  expect(await loadPlayer()).toEqual(p);
});
