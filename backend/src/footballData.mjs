import { validatePublicHttpsUrl } from './validation.mjs';

export const FOOTBALL_COMPETITIONS = Object.freeze([
  Object.freeze({ code: 'PL', name: 'Premier League', area: 'England', wcSlug: 'eng.1', ofSlug: 'en.1', hasStandings: true }),
  Object.freeze({ code: 'PD', name: 'La Liga', area: 'Spain', wcSlug: 'esp.1', ofSlug: 'es.1', hasStandings: true }),
  Object.freeze({ code: 'SA', name: 'Serie A', area: 'Italy', wcSlug: 'ita.1', ofSlug: 'it.1', hasStandings: true }),
  Object.freeze({ code: 'BL1', name: 'Bundesliga', area: 'Germany', wcSlug: 'ger.1', ofSlug: 'de.1', hasStandings: true }),
  Object.freeze({ code: 'FL1', name: 'Ligue 1', area: 'France', wcSlug: 'fra.1', ofSlug: 'fr.1', hasStandings: true }),
  Object.freeze({ code: 'CL', name: 'UEFA Champions League', area: 'Europe', wcSlug: '', ofSlug: 'uefa.cl', hasStandings: true }),
  Object.freeze({ code: 'DED', name: 'Eredivisie', area: 'Netherlands', wcSlug: 'ned.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'PPL', name: 'Primeira Liga', area: 'Portugal', wcSlug: 'por.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'MLS', name: 'MLS', area: 'United States', wcSlug: 'usa.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'BRA', name: 'Brasileirão Série A', area: 'Brazil', wcSlug: 'bra.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'ARG', name: 'Liga Profesional', area: 'Argentina', wcSlug: 'arg.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'TUR', name: 'Süper Lig', area: 'Turkey', wcSlug: 'tur.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'KSA', name: 'Saudi Pro League', area: 'Saudi Arabia', wcSlug: 'ksa.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'JPN', name: 'J.League', area: 'Japan', wcSlug: 'jpn.1', ofSlug: '', hasStandings: true }),
  Object.freeze({ code: 'FAC', name: 'English FA Cup', area: 'England', wcSlug: 'eng.fa', ofSlug: '', hasStandings: false }),
]);

const COMPETITION_BY_CODE = new Map(FOOTBALL_COMPETITIONS.map((c) => [c.code, c]));
const ALLOWED_MATCH_STATUSES = new Set([
  'SCHEDULED',
  'TIMED',
  'IN_PLAY',
  'PAUSED',
  'LIVE',
  'FINISHED',
]);
const ALLOWED_SEASONS = new Set(['', 'current', '2026-27', '2025-26', '2024-25']);

function normalizeCompetitionCode(raw) {
  const code = String(raw || '').trim().toUpperCase();
  return COMPETITION_BY_CODE.has(code) ? code : null;
}

function normalizeMatchStatus(raw) {
  if (raw === undefined || raw === null || String(raw).trim() === '') return '';
  const status = String(raw).trim().toUpperCase();
  return ALLOWED_MATCH_STATUSES.has(status) ? status : null;
}

function normalizeSeasonFilter(raw) {
  if (raw === undefined || raw === null || String(raw).trim() === '') return 'current';
  const clean = String(raw).trim().toLowerCase();
  if (!ALLOWED_SEASONS.has(clean)) return null;
  return clean === '' || clean === '2026-27' ? 'current' : clean;
}

function safeCrestUrl(raw) {
  const clean = String(raw || '').trim();
  if (!clean) return '';
  return validatePublicHttpsUrl(clean) || '';
}

function toSafeInt(value, fallback = 0) {
  const num = Number(value);
  return Number.isFinite(num) ? Math.trunc(num) : fallback;
}

function toNullableScore(value) {
  if (value === null || value === undefined || value === '') return null;
  const num = Number(value);
  return Number.isFinite(num) && num >= 0 ? Math.trunc(num) : null;
}

function createShortTtlCache({ ttlMs = 60_000, maxEntries = 80, now = () => Date.now() } = {}) {
  const entries = new Map();
  return {
    get(key, overrideTtlMs = ttlMs) {
      const entry = entries.get(key);
      if (!entry) return null;
      if (now() - entry.cachedAtMs >= overrideTtlMs) {
        entries.delete(key);
        return null;
      }
      return entry.value;
    },
    set(key, value) {
      const currentMs = now();
      if (entries.size >= maxEntries) {
        for (const [k, entry] of entries.entries()) {
          if (currentMs - entry.cachedAtMs >= ttlMs) {
            entries.delete(k);
          }
        }
        if (entries.size >= maxEntries) {
          const oldest = entries.keys().next().value;
          if (oldest !== undefined) entries.delete(oldest);
        }
      }
      entries.set(key, { cachedAtMs: currentMs, value });
    },
  };
}

export function normalizeStandingsResponse(raw, competitionCode, freshnessIso = new Date().toISOString()) {
  const competition = COMPETITION_BY_CODE.get(competitionCode) || {
    code: competitionCode,
    name: String(raw?.competition?.name || competitionCode),
    area: String(raw?.area?.name || ''),
  };
  const standingsList = Array.isArray(raw?.standings) ? raw.standings : [];
  const totalTable =
    standingsList.find((s) => String(s?.type || '').toUpperCase() === 'TOTAL') ||
    standingsList[0] ||
    null;
  const rawRows = Array.isArray(totalTable?.table) ? totalTable.table : [];

  const table = rawRows
    .map((row) => {
      const team = row?.team || {};
      const teamName = String(team?.name || '').trim();
      if (!teamName) return null;
      return {
        position: Math.max(1, toSafeInt(row?.position, 1)),
        teamId: toSafeInt(team?.id, 0),
        teamName,
        shortName: String(team?.shortName || teamName).trim(),
        tla: String(team?.tla || '').trim().toUpperCase().slice(0, 4),
        crestUrl: safeCrestUrl(team?.crest),
        played: Math.max(0, toSafeInt(row?.playedGames, 0)),
        won: Math.max(0, toSafeInt(row?.won, 0)),
        draw: Math.max(0, toSafeInt(row?.draw, 0)),
        lost: Math.max(0, toSafeInt(row?.lost, 0)),
        goalsFor: Math.max(0, toSafeInt(row?.goalsFor, 0)),
        goalsAgainst: Math.max(0, toSafeInt(row?.goalsAgainst, 0)),
        goalDifference: toSafeInt(row?.goalDifference, 0),
        points: Math.max(0, toSafeInt(row?.points, 0)),
      };
    })
    .filter(Boolean);

  return {
    competition: {
      code: competition.code,
      name: String(raw?.competition?.name || competition.name),
      area: String(raw?.area?.name || competition.area),
    },
    season: String(raw?.season?.startDate || '').slice(0, 4),
    matchday: toNullableScore(raw?.season?.currentMatchday),
    table,
    source: 'football-data.org',
    freshnessIso,
  };
}

export function normalizeMatchesResponse(raw, competitionCode, statusFilter = '', freshnessIso = new Date().toISOString()) {
  const competition = COMPETITION_BY_CODE.get(competitionCode) || {
    code: competitionCode,
    name: String(raw?.competition?.name || competitionCode),
    area: String(raw?.area?.name || ''),
  };
  const rawMatches = Array.isArray(raw?.matches) ? raw.matches : [];
  const matches = rawMatches
    .map((m) => {
      const id = toSafeInt(m?.id, 0);
      const homeName = String(m?.homeTeam?.shortName || m?.homeTeam?.name || '').trim();
      const awayName = String(m?.awayTeam?.shortName || m?.awayTeam?.name || '').trim();
      if (!homeName || !awayName) return null;
      const fullTime = m?.score?.fullTime || {};
      const regularTime = m?.score?.regularTime || {};
      const homeScore = toNullableScore(fullTime.home ?? regularTime.home);
      const awayScore = toNullableScore(fullTime.away ?? regularTime.away);
      return {
        matchId: id,
        utcDate: String(m?.utcDate || '').trim(),
        status: String(m?.status || 'SCHEDULED').trim().toUpperCase(),
        matchday: toNullableScore(m?.matchday),
        stage: String(m?.stage || '').trim(),
        homeTeam: homeName,
        homeTla: String(m?.homeTeam?.tla || '').trim().toUpperCase().slice(0, 4),
        homeCrestUrl: safeCrestUrl(m?.homeTeam?.crest),
        awayTeam: awayName,
        awayTla: String(m?.awayTeam?.tla || '').trim().toUpperCase().slice(0, 4),
        awayCrestUrl: safeCrestUrl(m?.awayTeam?.crest),
        homeScore,
        awayScore,
        winner: String(m?.score?.winner || '').trim().toUpperCase(),
        clock: '',
        venue: '',
      };
    })
    .filter(Boolean)
    .slice(0, 40);

  return {
    competition: {
      code: competition.code,
      name: String(raw?.competition?.name || competition.name),
      area: String(raw?.area?.name || competition.area),
    },
    statusFilter,
    season: 'current',
    matches,
    source: 'football-data.org',
    freshnessIso,
  };
}

function readWorldCup26StatMap(statsArray) {
  const map = new Map();
  if (!Array.isArray(statsArray)) return map;
  for (const item of statsArray) {
    const name = String(item?.name || item?.abbreviation || '').trim();
    if (!name) continue;
    map.set(name, item?.displayValue ?? item?.value ?? 0);
  }
  return map;
}

export function normalizeWorldCup26Standings(raw, competitionCode, freshnessIso = '') {
  const competition = COMPETITION_BY_CODE.get(competitionCode) || {
    code: competitionCode,
    name: String(raw?.name || competitionCode),
    area: '',
  };
  const children = Array.isArray(raw?.children) ? raw.children : [];
  const entries = children[0]?.standings?.entries;
  const rawRows = Array.isArray(entries) ? entries : [];

  const table = rawRows
    .map((entry, idx) => {
      const team = entry?.team || {};
      const teamName = String(team?.displayName || team?.name || '').trim();
      if (!teamName) return null;
      const stats = readWorldCup26StatMap(entry?.stats);
      const played = Math.max(0, toSafeInt(stats.get('gamesPlayed'), 0));
      const won = Math.max(0, toSafeInt(stats.get('wins'), 0));
      const draw = Math.max(0, toSafeInt(stats.get('ties'), 0));
      const lost = Math.max(0, toSafeInt(stats.get('losses'), 0));
      const goalsFor = Math.max(0, toSafeInt(stats.get('pointsFor'), 0));
      const goalsAgainst = Math.max(0, toSafeInt(stats.get('pointsAgainst'), 0));
      const goalDifference = toSafeInt(stats.get('pointDifferential'), goalsFor - goalsAgainst);
      const points = Math.max(0, toSafeInt(stats.get('points'), 0));
      const rank = Math.max(1, toSafeInt(entry?.rank ?? stats.get('rank'), idx + 1));

      return {
        position: rank,
        teamId: toSafeInt(team?.id, 0),
        teamName,
        shortName: String(team?.shortDisplayName || teamName).trim(),
        tla: String(team?.abbreviation || '').trim().toUpperCase().slice(0, 4),
        crestUrl: safeCrestUrl(team?.logo),
        played,
        won,
        draw,
        lost,
        goalsFor,
        goalsAgainst,
        goalDifference,
        points,
      };
    })
    .filter(Boolean)
    .sort((a, b) => a.position - b.position);

  const seasonYear = raw?.season ? String(raw.season) : '';
  return {
    competition: {
      code: competition.code,
      name: String(raw?.name || competition.name),
      area: competition.area,
    },
    season: seasonYear,
    matchday: table.length > 0 ? Math.max(...table.map((r) => r.played)) : null,
    table,
    source: 'worldcup26.ir',
    freshnessIso: String(freshnessIso || '').trim(),
    note:
      table.length === 0
        ? `No standings table published for ${competition.name} (knockout cup or season not started).`
        : '',
  };
}

function mapWorldCup26Status(statusObj) {
  const type = statusObj?.type || {};
  const state = String(type?.state || '').trim().toLowerCase();
  const typeName = String(type?.name || '').trim().toUpperCase();
  const completed = Boolean(type?.completed) || state === 'post';

  if (completed) return 'FINISHED';
  if (state === 'in') {
    if (typeName.includes('HALFTIME') || typeName.includes('PAUSED')) return 'PAUSED';
    return 'LIVE';
  }
  return 'SCHEDULED';
}

export function normalizeWorldCup26Events(
  rawEvents,
  competitionCode,
  statusFilter = '',
  freshnessIso = ''
) {
  const competition = COMPETITION_BY_CODE.get(competitionCode) || {
    code: competitionCode,
    name: competitionCode,
    area: '',
  };
  const deduped = new Map();
  for (const ev of Array.isArray(rawEvents) ? rawEvents : []) {
    const id = String(ev?.id || '').trim();
    if (!id) continue;
    deduped.set(id, ev);
  }

  const normalized = [];
  for (const ev of deduped.values()) {
    const comp0 = Array.isArray(ev?.competitions) ? ev.competitions[0] : null;
    const competitors = Array.isArray(comp0?.competitors) ? comp0.competitors : [];
    const home = competitors.find((c) => c?.homeAway === 'home') || competitors[0];
    const away = competitors.find((c) => c?.homeAway === 'away') || competitors[1];
    const homeTeamObj = home?.team || {};
    const awayTeamObj = away?.team || {};
    const homeName = String(homeTeamObj?.shortDisplayName || homeTeamObj?.displayName || homeTeamObj?.name || '').trim();
    const awayName = String(awayTeamObj?.shortDisplayName || awayTeamObj?.displayName || awayTeamObj?.name || '').trim();
    if (!homeName || !awayName) continue;

    const statusObj = comp0?.status || ev?.status || {};
    const status = mapWorldCup26Status(statusObj);
    const isStarted = status === 'LIVE' || status === 'PAUSED' || status === 'IN_PLAY' || status === 'FINISHED';

    // WorldCup26 sets score="0" on pre-match fixtures; keep scheduled scores null so we never display unplayed 0-0
    const homeScore = isStarted ? toNullableScore(home?.score) : null;
    const awayScore = isStarted ? toNullableScore(away?.score) : null;

    let winner = '';
    if (status === 'FINISHED' && homeScore !== null && awayScore !== null) {
      winner = homeScore > awayScore ? 'HOME_TEAM' : awayScore > homeScore ? 'AWAY_TEAM' : 'DRAW';
    }

    const venueName =
      typeof comp0?.venue === 'string'
        ? comp0.venue.trim()
        : String(comp0?.venue?.fullName || ev?.venue?.fullName || '').trim();

    normalized.push({
      matchId: toSafeInt(ev?.id, 0),
      utcDate: String(ev?.date || comp0?.date || '').trim(),
      status,
      matchday: null,
      stage: String(ev?.season?.slug || '').replace(/-/g, ' ').trim(),
      homeTeam: homeName,
      homeTla: String(homeTeamObj?.abbreviation || '').trim().toUpperCase().slice(0, 4),
      homeCrestUrl: safeCrestUrl(homeTeamObj?.logo),
      awayTeam: awayName,
      awayTla: String(awayTeamObj?.abbreviation || '').trim().toUpperCase().slice(0, 4),
      awayCrestUrl: safeCrestUrl(awayTeamObj?.logo),
      homeScore,
      awayScore,
      winner,
      clock: status === 'LIVE' || status === 'PAUSED' ? String(statusObj?.displayClock || '').trim() : '',
      venue: venueName,
    });
  }

  let filtered = normalized;
  if (statusFilter === 'LIVE' || statusFilter === 'IN_PLAY' || statusFilter === 'PAUSED') {
    filtered = normalized.filter((m) => m.status === 'LIVE' || m.status === 'PAUSED' || m.status === 'IN_PLAY');
    filtered.sort((a, b) => a.utcDate.localeCompare(b.utcDate));
  } else if (statusFilter === 'FINISHED') {
    filtered = normalized.filter((m) => m.status === 'FINISHED');
    filtered.sort((a, b) => b.utcDate.localeCompare(a.utcDate));
  } else if (statusFilter === 'SCHEDULED' || statusFilter === 'TIMED') {
    filtered = normalized.filter((m) => m.status === 'SCHEDULED' || m.status === 'TIMED');
    filtered.sort((a, b) => a.utcDate.localeCompare(b.utcDate));
  } else {
    filtered.sort((a, b) => b.utcDate.localeCompare(a.utcDate));
  }

  return {
    competition: {
      code: competition.code,
      name: competition.name,
      area: competition.area,
    },
    statusFilter,
    season: 'current',
    matches: filtered.slice(0, 40),
    source: 'worldcup26.ir',
    freshnessIso: String(freshnessIso || '').trim(),
  };
}

export function normalizeWorldCup26MatchEventsPayload(rawSummary, rawPlays, competitionCode, matchId) {
  const headerComp = rawSummary?.header?.competitions?.[0] || {};
  const competitors = Array.isArray(headerComp?.competitors) ? headerComp.competitors : [];
  const home = competitors.find((c) => c?.homeAway === 'home') || competitors[0];
  const away = competitors.find((c) => c?.homeAway === 'away') || competitors[1];
  const homeTeamId = String(home?.team?.id || home?.id || '').trim();
  const awayTeamId = String(away?.team?.id || away?.id || '').trim();

  const detailItems = Array.isArray(headerComp?.details) && headerComp.details.length > 0
    ? headerComp.details
    : Array.isArray(rawSummary?.keyEvents)
      ? rawSummary.keyEvents
      : [];

  const events = [];
  if (detailItems.length > 0) {
    for (let i = 0; i < detailItems.length; i++) {
      const item = detailItems[i];
      const rawType = String(item?.type?.text || '').trim();
      const lower = rawType.toLowerCase();
      let eventType = 'EVENT';
      if (item?.redCard || lower.includes('red card')) eventType = 'RED_CARD';
      else if (item?.yellowCard || lower.includes('yellow card')) eventType = 'YELLOW_CARD';
      else if (item?.ownGoal || lower.includes('own goal')) eventType = 'OWN_GOAL';
      else if (item?.penaltyKick || lower.includes('penalty')) eventType = 'PENALTY';
      else if (item?.scoringPlay || lower.includes('goal')) eventType = 'GOAL';
      else if (lower.includes('substitut')) eventType = 'SUBSTITUTION';

      const athletes = Array.isArray(item?.athletesInvolved) ? item.athletesInvolved : [];
      const playerName = athletes.map((a) => String(a?.shortName || a?.displayName || '').trim()).filter(Boolean).join(' • ');
      const teamId = String(item?.team?.id || '').trim();
      const teamSide = teamId && teamId === homeTeamId ? 'HOME' : teamId && teamId === awayTeamId ? 'AWAY' : '';
      const minute = String(item?.clock?.displayValue || '').trim();

      events.push({
        eventId: `${matchId}_d_${i}`,
        minute,
        type: eventType,
        label: rawType || eventType,
        teamSide,
        playerName,
        detail: playerName ? `${rawType || eventType}: ${playerName}` : rawType || eventType,
      });
    }
  } else if (Array.isArray(rawPlays?.items)) {
    const interesting = rawPlays.items.filter(
      (p) => p?.scoringPlay || p?.yellowCard || p?.redCard || p?.substitution
    );
    for (let i = 0; i < interesting.length && events.length < 40; i++) {
      const item = interesting[i];
      const rawType = String(item?.type?.text || item?.type?.type || '').trim();
      let eventType = 'EVENT';
      if (item?.redCard) eventType = 'RED_CARD';
      else if (item?.yellowCard) eventType = 'YELLOW_CARD';
      else if (item?.ownGoal) eventType = 'OWN_GOAL';
      else if (item?.penaltyKick) eventType = 'PENALTY';
      else if (item?.scoringPlay) eventType = 'GOAL';
      else if (item?.substitution) eventType = 'SUBSTITUTION';

      const sideRaw = String(item?.team?.side || '').toLowerCase();
      const teamSide = sideRaw === 'home' ? 'HOME' : sideRaw === 'away' ? 'AWAY' : '';
      events.push({
        eventId: String(item?.id || `${matchId}_p_${i}`),
        minute: String(item?.clock?.displayValue || '').trim(),
        type: eventType,
        label: rawType || eventType,
        teamSide,
        playerName: '',
        detail: String(item?.text || item?.alternativeText || rawType || '').trim(),
      });
    }
  }

  return {
    competitionCode,
    matchId: toSafeInt(matchId, 0),
    homeTeam: String(home?.team?.shortDisplayName || home?.team?.displayName || '').trim(),
    awayTeam: String(away?.team?.shortDisplayName || away?.team?.displayName || '').trim(),
    venue: String(rawSummary?.gameInfo?.venue?.fullName || '').trim(),
    status: mapWorldCup26Status(headerComp?.status || {}),
    clock: String(headerComp?.status?.displayClock || '').trim(),
    events,
    source: 'worldcup26.ir',
  };
}

export function normalizeOpenFootballMatches(
  raw,
  competitionCode,
  { statusFilter = '', season = '2026-27', sourceLabel = '', freshnessIso = new Date().toISOString() } = {}
) {
  const competition = COMPETITION_BY_CODE.get(competitionCode) || {
    code: competitionCode,
    name: String(raw?.name || competitionCode),
    area: '',
  };
  const rawMatches = Array.isArray(raw?.matches) ? raw.matches : [];
  const normalized = [];

  for (let i = 0; i < rawMatches.length; i++) {
    const m = rawMatches[i];
    const homeTeam = String(m?.team1 || '').trim();
    const awayTeam = String(m?.team2 || '').trim();
    if (!homeTeam || !awayTeam) continue;

    const datePart = String(m?.date || '').trim();
    const timePart = String(m?.time || '').trim();
    const utcDate = datePart ? `${datePart}T${timePart ? timePart : '00:00'}:00Z` : '';

    let homeScore = null;
    let awayScore = null;
    if (Array.isArray(m?.score)) {
      homeScore = toNullableScore(m.score[0]);
      awayScore = toNullableScore(m.score[1]);
    } else if (m?.score && typeof m.score === 'object') {
      const tuple = Array.isArray(m.score.ft) ? m.score.ft : Array.isArray(m.score.et) ? m.score.et : null;
      if (tuple) {
        homeScore = toNullableScore(tuple[0]);
        awayScore = toNullableScore(tuple[1]);
      }
    }

    const finished = homeScore !== null && awayScore !== null;
    const status = finished ? 'FINISHED' : 'SCHEDULED';
    const winner = finished
      ? homeScore > awayScore
        ? 'HOME_TEAM'
        : awayScore > homeScore
          ? 'AWAY_TEAM'
          : 'DRAW'
      : '';
    const roundText = String(m?.round || '').trim();
    const mdMatch = roundText.match(/(\d+)/);

    normalized.push({
      matchId: i + 1,
      utcDate,
      status,
      matchday: mdMatch ? Number.parseInt(mdMatch[1], 10) : null,
      stage: roundText,
      homeTeam,
      homeTla: '',
      homeCrestUrl: '',
      awayTeam,
      awayTla: '',
      awayCrestUrl: '',
      homeScore,
      awayScore,
      winner,
      clock: '',
      venue: '',
    });
  }

  let filtered = normalized;
  if (statusFilter === 'FINISHED') {
    filtered = normalized.filter((m) => m.status === 'FINISHED');
    filtered.sort((a, b) => b.utcDate.localeCompare(a.utcDate));
  } else if (statusFilter === 'SCHEDULED' || statusFilter === 'TIMED') {
    filtered = normalized.filter((m) => m.status === 'SCHEDULED');
    filtered.sort((a, b) => a.utcDate.localeCompare(b.utcDate));
  } else if (statusFilter === 'LIVE' || statusFilter === 'IN_PLAY' || statusFilter === 'PAUSED') {
    // OpenFootball is static JSON archive and does not provide live in-play scores
    filtered = [];
  } else {
    filtered.sort((a, b) => b.utcDate.localeCompare(a.utcDate));
  }

  return {
    competition: {
      code: competition.code,
      name: String(raw?.name || competition.name),
      area: competition.area,
    },
    statusFilter,
    season,
    matches: filtered.slice(0, 40),
    source: sourceLabel || `openfootball.github.io (${season})`,
    freshnessIso,
  };
}

/**
 * Unified football data provider with source attribution & response caching:
 * 1) Primary zero-key live provider: WorldCup26 Football API (https://worldcup26.ir)
 * 2) Secondary zero-key fallback & historical archive: OpenFootball JSON
 * 3) Optional authenticated provider: football-data.org v4 (when FOOTBALL_DATA_API_KEY is set)
 * Never fabricates matches, scores, tables, or match events.
 */
export function createFootballDataClient({
  config,
  fetchImpl = globalThis.fetch,
  timeoutMs = 15_000,
  now = () => Date.now(),
  cacheTtlMs = 60_000,
} = {}) {
  const apiKey = String(config?.apiKey || '').trim();
  const baseUrl = String(config?.baseUrl || 'https://api.football-data.org/v4')
    .trim()
    .replace(/\/+$/, '');
  const worldcup26Enabled = config?.worldcup26Enabled !== false;
  const worldcup26BaseUrl = String(config?.worldcup26BaseUrl || 'https://worldcup26.ir')
    .trim()
    .replace(/\/+$/, '');
  const openFootballEnabled = config?.openFootballEnabled !== false;
  const openFootballBaseUrl = String(
    config?.openFootballBaseUrl || 'https://raw.githubusercontent.com/openfootball/football.json/master'
  )
    .trim()
    .replace(/\/+$/, '');

  const footballDataOrgConfigured = Boolean(apiKey);
  const isConfigured = footballDataOrgConfigured || worldcup26Enabled || openFootballEnabled;
  const activeProviderLabel = [
    worldcup26Enabled ? 'worldcup26.ir' : null,
    openFootballEnabled ? 'openfootball.github.io' : null,
    footballDataOrgConfigured ? 'football-data.org' : null,
  ]
    .filter(Boolean)
    .join(' + ') || 'unconfigured';

  const cache = createShortTtlCache({ ttlMs: cacheTtlMs, maxEntries: 120, now });

  async function fetchJson(url, headers = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(url, {
        method: 'GET',
        signal: controller.signal,
        headers: {
          Accept: 'application/json',
          ...headers,
        },
      });
      const text = await response.text();
      let data = null;
      try {
        data = text ? JSON.parse(text) : null;
      } catch {
        data = null;
      }
      if (!response.ok) {
        const providerMsg = String(data?.message || data?.error || '').trim();
        const err = new Error(
          providerMsg || `Football data provider failed (HTTP ${response.status}).`
        );
        err.statusCode =
          response.status === 429
            ? 429
            : response.status === 404
              ? 404
              : response.status === 403 || response.status === 401
                ? 502
                : 502;
        throw err;
      }
      return data;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Football data request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function fetchWorldCup26MetaFreshness() {
    const cached = cache.get('wc:meta', Math.max(cacheTtlMs, 90_000));
    if (cached !== null) return cached;
    try {
      const meta = await fetchJson(`${worldcup26BaseUrl}/get/soccer/meta`);
      const syncAt = String(meta?.lastSuccessfulSyncAt || meta?.generatedAt || '').trim();
      cache.set('wc:meta', syncAt);
      return syncAt;
    } catch {
      return '';
    }
  }

  async function fetchWorldCup26SeasonEvents(wcSlug) {
    const cacheKey = `wc:season:${wcSlug}`;
    const cached = cache.get(cacheKey, Math.max(cacheTtlMs, 120_000));
    if (cached) return { ...cached, fromCache: true };

    const [metaFreshness, scoreboardRes, page1] = await Promise.all([
      fetchWorldCup26MetaFreshness(),
      fetchJson(`${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(wcSlug)}/scoreboard`).catch(() => null),
      fetchJson(`${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(wcSlug)}/fixtures?page=1`),
    ]);

    const allEvents = [
      ...(Array.isArray(scoreboardRes?.events) ? scoreboardRes.events : []),
      ...(Array.isArray(page1?.events) ? page1.events : []),
    ];

    const totalPages = Math.min(Math.max(1, toSafeInt(page1?.pageCount, 1)), 6);
    if (totalPages > 1) {
      const extraPromises = [];
      for (let p = 2; p <= totalPages; p++) {
        extraPromises.push(
          fetchJson(`${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(wcSlug)}/fixtures?page=${p}`).catch(
            () => null
          )
        );
      }
      const extraPages = await Promise.all(extraPromises);
      for (const page of extraPages) {
        if (Array.isArray(page?.events)) {
          allEvents.push(...page.events);
        }
      }
    }

    const bundle = { events: allEvents, freshnessIso: metaFreshness };
    cache.set(cacheKey, bundle);
    return { ...bundle, fromCache: false };
  }

  async function requestFootballDataOrg(apiPath) {
    if (!footballDataOrgConfigured) {
      const err = new Error(
        'FOOTBALL_DATA_API_KEY is not configured on the backend server. Add a free key from football-data.org at /setup.'
      );
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }
    return fetchJson(`${baseUrl}${apiPath}`, { 'X-Auth-Token': apiKey });
  }

  async function getStandings(rawCompetitionCode) {
    const code = normalizeCompetitionCode(rawCompetitionCode);
    if (!code) {
      const err = new Error(
        `Unsupported competition code. Allowed: ${FOOTBALL_COMPETITIONS.map((c) => c.code).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const comp = COMPETITION_BY_CODE.get(code);
    const cacheKey = `standings:${code}`;
    const cached = cache.get(cacheKey, Math.max(cacheTtlMs, 90_000));
    if (cached) {
      return { ...cached, cached: true };
    }

    if (!isConfigured) {
      const err = new Error(
        'No football data providers are enabled or configured on the backend server.'
      );
      err.statusCode = 503;
      throw err;
    }

    // Prefer football-data.org when explicitly configured for legacy compatibility, else WorldCup26 zero-key primary
    if (footballDataOrgConfigured) {
      try {
        const raw = await requestFootballDataOrg(`/competitions/${encodeURIComponent(code)}/standings`);
        const normalized = normalizeStandingsResponse(raw, code, new Date(now()).toISOString());
        cache.set(cacheKey, normalized);
        return { ...normalized, cached: false };
      } catch (err) {
        if (!worldcup26Enabled || !comp?.wcSlug) {
          throw err;
        }
      }
    }

    if (worldcup26Enabled && comp?.wcSlug) {
      const [metaFreshness, raw] = await Promise.all([
        fetchWorldCup26MetaFreshness(),
        fetchJson(`${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(comp.wcSlug)}/standings`),
      ]);
      const normalized = normalizeWorldCup26Standings(raw, code, metaFreshness);
      cache.set(cacheKey, normalized);
      return { ...normalized, cached: false };
    }

    const err = new Error(
      `${comp?.name || code} live standings require FOOTBALL_DATA_API_KEY (unavailable on zero-key providers).`
    );
    err.code = 'NOT_CONFIGURED';
    err.statusCode = 503;
    throw err;
  }

  async function getMatches(rawCompetitionCode, { status = '', season = 'current' } = {}) {
    const code = normalizeCompetitionCode(rawCompetitionCode);
    if (!code) {
      const err = new Error(
        `Unsupported competition code. Allowed: ${FOOTBALL_COMPETITIONS.map((c) => c.code).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const normalizedStatus = normalizeMatchStatus(status);
    if (normalizedStatus === null) {
      const err = new Error(
        `Unsupported match status. Allowed: ${Array.from(ALLOWED_MATCH_STATUSES).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const normalizedSeason = normalizeSeasonFilter(season);
    if (normalizedSeason === null) {
      const err = new Error(
        `Unsupported season filter. Allowed: current, 2026-27, 2025-26, 2024-25.`
      );
      err.statusCode = 400;
      throw err;
    }

    const comp = COMPETITION_BY_CODE.get(code);
    const cacheKey = `matches:${code}:${normalizedSeason}:${normalizedStatus}`;
    const isLiveFilter =
      normalizedStatus === 'LIVE' ||
      normalizedStatus === 'IN_PLAY' ||
      normalizedStatus === 'PAUSED';
    const effectiveTtl = isLiveFilter
      ? Math.min(cacheTtlMs, 30_000)
      : normalizedSeason !== 'current'
        ? Math.max(cacheTtlMs, 300_000)
        : Math.max(cacheTtlMs, 90_000);

    const cached = cache.get(cacheKey, effectiveTtl);
    if (cached) {
      return { ...cached, cached: true };
    }

    if (!isConfigured) {
      const err = new Error(
        'No football data providers are enabled or configured on the backend server.'
      );
      err.statusCode = 503;
      throw err;
    }

    // Historical archive path -> OpenFootball secondary JSON
    if (normalizedSeason !== 'current') {
      if (!openFootballEnabled || !comp?.ofSlug) {
        const err = new Error(
          `Historical season ${normalizedSeason} is unavailable for ${comp?.name || code} in OpenFootball.`
        );
        err.statusCode = 404;
        throw err;
      }
      const raw = await fetchJson(
        `${openFootballBaseUrl}/${encodeURIComponent(normalizedSeason)}/${encodeURIComponent(comp.ofSlug)}.json`
      );
      const normalized = normalizeOpenFootballMatches(raw, code, {
        statusFilter: normalizedStatus,
        season: normalizedSeason,
        sourceLabel: `openfootball.github.io (${normalizedSeason})`,
        freshnessIso: new Date(now()).toISOString(),
      });
      cache.set(cacheKey, normalized);
      return { ...normalized, cached: false };
    }

    // Optional football-data.org primary when API key explicitly configured
    if (footballDataOrgConfigured) {
      try {
        const query = normalizedStatus
          ? `?status=${encodeURIComponent(normalizedStatus)}`
          : '';
        const raw = await requestFootballDataOrg(
          `/competitions/${encodeURIComponent(code)}/matches${query}`
        );
        const normalized = normalizeMatchesResponse(raw, code, normalizedStatus, new Date(now()).toISOString());
        cache.set(cacheKey, normalized);
        return { ...normalized, cached: false };
      } catch (err) {
        if ((!worldcup26Enabled || !comp?.wcSlug) && (!openFootballEnabled || !comp?.ofSlug)) {
          throw err;
        }
      }
    }

    // WorldCup26 primary zero-key provider
    let primaryErr = null;
    if (worldcup26Enabled && comp?.wcSlug) {
      try {
        if (isLiveFilter) {
          const [metaFreshness, scoreboard] = await Promise.all([
            fetchWorldCup26MetaFreshness(),
            fetchJson(
              `${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(comp.wcSlug)}/scoreboard`
            ),
          ]);
          const normalized = normalizeWorldCup26Events(
            scoreboard?.events || [],
            code,
            normalizedStatus,
            metaFreshness
          );
          cache.set(cacheKey, normalized);
          return { ...normalized, cached: false };
        }

        const bundle = await fetchWorldCup26SeasonEvents(comp.wcSlug);
        const normalized = normalizeWorldCup26Events(
          bundle.events,
          code,
          normalizedStatus,
          bundle.freshnessIso
        );
        if (normalized.matches.length > 0 || !openFootballEnabled || !comp?.ofSlug) {
          cache.set(cacheKey, normalized);
          return { ...normalized, cached: Boolean(bundle.fromCache) };
        }
      } catch (err) {
        primaryErr = err;
      }
    }

    // Secondary fallback -> OpenFootball current 2026-27 JSON (fixtures & historical results, never live)
    if (openFootballEnabled && comp?.ofSlug && comp.code !== 'CL' && !isLiveFilter) {
      try {
        const raw = await fetchJson(
          `${openFootballBaseUrl}/2026-27/${encodeURIComponent(comp.ofSlug)}.json`
        );
        const normalized = normalizeOpenFootballMatches(raw, code, {
          statusFilter: normalizedStatus,
          season: '2026-27',
          sourceLabel: 'openfootball.github.io (2026-27 fallback)',
          freshnessIso: new Date(now()).toISOString(),
        });
        cache.set(cacheKey, normalized);
        return { ...normalized, cached: false };
      } catch (secondaryErr) {
        throw primaryErr || secondaryErr;
      }
    }

    if (primaryErr) throw primaryErr;

    const err = new Error(
      `${comp?.name || code} live 2026-27 data is unavailable on WorldCup26/OpenFootball without FOOTBALL_DATA_API_KEY (select season 2024-25 archive or add a key at /setup).`
    );
    err.code = 'NOT_CONFIGURED';
    err.statusCode = 503;
    throw err;
  }

  async function getMatchEvents(rawCompetitionCode, rawMatchId) {
    const code = normalizeCompetitionCode(rawCompetitionCode);
    if (!code) {
      const err = new Error(
        `Unsupported competition code. Allowed: ${FOOTBALL_COMPETITIONS.map((c) => c.code).join(', ')}.`
      );
      err.statusCode = 400;
      throw err;
    }
    const cleanMatchId = String(rawMatchId || '').trim();
    if (!/^[a-zA-Z0-9_-]{1,64}$/.test(cleanMatchId)) {
      const err = new Error('Invalid matchId.');
      err.statusCode = 400;
      throw err;
    }
    const comp = COMPETITION_BY_CODE.get(code);
    if (!worldcup26Enabled || !comp?.wcSlug) {
      const err = new Error(`Match events are unavailable for ${comp?.name || code}.`);
      err.statusCode = 503;
      throw err;
    }
    const cacheKey = `events:${code}:${cleanMatchId}`;
    const cached = cache.get(cacheKey, Math.max(cacheTtlMs, 30_000));
    if (cached) {
      return { ...cached, cached: true };
    }

    const summary = await fetchJson(
      `${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(comp.wcSlug)}/events/${encodeURIComponent(cleanMatchId)}`
    );
    const hasDetails =
      (Array.isArray(summary?.header?.competitions?.[0]?.details) &&
        summary.header.competitions[0].details.length > 0) ||
      (Array.isArray(summary?.keyEvents) && summary.keyEvents.length > 0);
    const plays = hasDetails
      ? null
      : await fetchJson(
          `${worldcup26BaseUrl}/get/soccer/${encodeURIComponent(comp.wcSlug)}/events/${encodeURIComponent(cleanMatchId)}/plays`
        ).catch(() => null);

    const normalized = normalizeWorldCup26MatchEventsPayload(summary, plays, code, cleanMatchId);
    cache.set(cacheKey, normalized);
    return { ...normalized, cached: false };
  }

  return {
    isConfigured,
    footballDataOrgConfigured,
    worldcup26Enabled,
    openFootballEnabled,
    provider: activeProviderLabel,
    competitions: FOOTBALL_COMPETITIONS,
    getStandings,
    getMatches,
    getMatchEvents,
  };
}
