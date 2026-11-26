import AsyncStorage from '@react-native-async-storage/async-storage';
import type { Player } from './types';
export const PLAYER_KEY = 'cc.player';
export const DEVICE_SEQ_KEY = 'cc.deviceSeq';
export async function loadPlayer(): Promise<Player | null> {
  const raw = await AsyncStorage.getItem(PLAYER_KEY);
  return raw ? (JSON.parse(raw) as Player) : null;
}
export async function savePlayer(p: Player): Promise<void> {
  await AsyncStorage.setItem(PLAYER_KEY, JSON.stringify(p));
}
export async function loadDeviceSeq(): Promise<number> {
  const n = Number(await AsyncStorage.getItem(DEVICE_SEQ_KEY));
  return Number.isInteger(n) && n > 0 ? n : 0;
}
export async function saveDeviceSeq(n: number): Promise<void> {
  await AsyncStorage.setItem(DEVICE_SEQ_KEY, String(n));
}
