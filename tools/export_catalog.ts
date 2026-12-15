import * as fs from 'fs';
import { THEME_LIST, BLOCK_PALETTES } from '__WEB__/src/game/themes';
import { BOARD_FRAMES, LOGIN_CALENDAR_REWARDS, TOWN_BUILDINGS, createDailyTasks, createWeeklyTasks, createMonthlyTasks, createInitialMilestoneLadders } from '__WEB__/src/game/catalog';
import { PIECE_SHAPES } from '__WEB__/src/game/pieces';
const out = {
  themes: THEME_LIST,
  palettes: BLOCK_PALETTES,
  frames: BOARD_FRAMES,
  login: LOGIN_CALENDAR_REWARDS,
  town: TOWN_BUILDINGS,
  daily: createDailyTasks(),
  weekly: createWeeklyTasks(),
  monthly: createMonthlyTasks(),
  milestones: createInitialMilestoneLadders(),
  pieces: PIECE_SHAPES.map(p => ({id:p.id,name:p.name,cells:p.cells,weight:p.weight})),
};
fs.writeFileSync(process.argv[2], JSON.stringify(out));
