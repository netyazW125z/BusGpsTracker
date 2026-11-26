<?php
header('Content-Type: application/json; charset=UTF-8');
date_default_timezone_set('UTC');

// IMPORTANT: replace this with a long random secret and enter the same value in the Android app.
$API_KEY = 'CHANGE_THIS_TO_A_LONG_RANDOM_SECRET';
$DATA_DIR = __DIR__ . '/data/';

function reply($ok, $message, $status = 200) {
    http_response_code($status);
    echo json_encode([
        'success' => $ok,
        'message' => $message,
        'server_time' => gmdate('c')
    ], JSON_UNESCAPED_UNICODE);
    exit;
}

if ($_SERVER['REQUEST_METHOD'] !== 'POST') reply(false, 'POST required', 405);
$key = $_SERVER['HTTP_X_API_KEY'] ?? '';
if (!hash_equals($API_KEY, $key)) reply(false, 'Unauthorized', 401);

$input = json_decode(file_get_contents('php://input'), true);
if (!is_array($input)) reply(false, 'Invalid JSON', 400);

$bus = trim((string)($input['bus_id'] ?? ''));
if (!preg_match('/^[A-Za-z0-9_-]{1,30}$/', $bus)) reply(false, 'Invalid bus_id', 400);
if (!is_dir($DATA_DIR) && !mkdir($DATA_DIR, 0750, true)) reply(false, 'Cannot create data directory', 500);

$file = $DATA_DIR . $bus . '.json';
$lock = fopen($DATA_DIR . $bus . '.lock', 'c');
if (!$lock || !flock($lock, LOCK_EX)) reply(false, 'Cannot lock bus record', 500);
$old = [];
if (is_file($file)) {
    $decoded = json_decode((string)file_get_contents($file), true);
    if (is_array($decoded)) $old = $decoded;
}

// A GPS update changes location fields but preserves the last note.
$record = $old;
$record['bus_id'] = $bus;
$record['received_at'] = gmdate('c');

if (array_key_exists('latitude', $input) || array_key_exists('longitude', $input)) {
    if (!isset($input['latitude'], $input['longitude']) || !is_numeric($input['latitude']) || !is_numeric($input['longitude'])) {
        reply(false, 'Both GPS coordinates are required', 400);
    }
    $lat = (float)$input['latitude'];
    $lon = (float)$input['longitude'];
    if ($lat < -90 || $lat > 90 || $lon < -180 || $lon > 180) reply(false, 'GPS out of range', 400);
    $record['latitude'] = $lat;
    $record['longitude'] = $lon;
    $record['accuracy'] = isset($input['accuracy']) && is_numeric($input['accuracy']) ? (float)$input['accuracy'] : null;
    $record['speed'] = isset($input['speed']) && is_numeric($input['speed']) ? (float)$input['speed'] : null;
    $record['timestamp'] = isset($input['timestamp']) ? (string)$input['timestamp'] : gmdate('c');
}

if (array_key_exists('note', $input)) {
    $note = trim((string)$input['note']);
    if ((function_exists('mb_strlen') ? mb_strlen($note, 'UTF-8') : strlen($note)) > 2000) reply(false, 'Note too long', 400);
    $record['note'] = $note;
    $record['note_timestamp'] = isset($input['note_timestamp']) ? (string)$input['note_timestamp'] : gmdate('c');
}

if (!isset($record['latitude'], $record['longitude']) && !array_key_exists('note', $input)) {
    reply(false, 'No GPS or note data received', 400);
}

$json = json_encode($record, JSON_PRETTY_PRINT | JSON_UNESCAPED_UNICODE | JSON_INVALID_UTF8_SUBSTITUTE);
if ($json === false) reply(false, 'JSON encoding failed', 500);
$tmp = $file . '.' . bin2hex(random_bytes(6)) . '.tmp';
if (file_put_contents($tmp, $json, LOCK_EX) === false) { flock($lock, LOCK_UN); fclose($lock); reply(false, 'Cannot write data', 500); }
if (!rename($tmp, $file)) { @unlink($tmp); flock($lock, LOCK_UN); fclose($lock); reply(false, 'Cannot replace data file', 500); }
flock($lock, LOCK_UN);
fclose($lock);
reply(true, 'Data received', 200);
