import cgi
import json
import shutil
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse


ROOT = Path(__file__).resolve().parents[1]
DATA_DIR = ROOT / "server_data"
SAMPLES_DIR = DATA_DIR / "samples"
MODELS_DIR = ROOT / "models"
ANDROID_MODELS_DIR = MODELS_DIR / "android"


class SpeechTuningHandler(BaseHTTPRequestHandler):
    server_version = "SpeechTuningMock/0.1"

    def do_POST(self):
        if self.path == "/api/transcriptions":
            self.handle_transcription()
            return
        if self.path == "/api/samples":
            self.handle_sample()
            return
        self.send_json(404, {"error": "not_found"})

    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/api/models/latest":
            self.handle_latest_model(parsed.query)
            return
        if parsed.path == "/api/health":
            self.send_json(200, {"status": "ok"})
            return
        self.send_json(404, {"error": "not_found"})

    def handle_transcription(self):
        form = self.read_multipart()
        language = read_text_field(form, "language", "zh")
        audio_item = form["audio"] if "audio" in form else None
        if audio_item is None or not getattr(audio_item, "filename", None):
            self.send_json(400, {"error": "audio_required"})
            return

        transcription_id = "tr_" + timestamp()
        target_dir = DATA_DIR / "transcriptions" / transcription_id
        target_dir.mkdir(parents=True, exist_ok=True)
        save_upload(audio_item, target_dir / safe_name(audio_item.filename))

        self.send_json(200, {
            "transcription_id": transcription_id,
            "language": language,
            "text": "这里是 mock Whisper 转写文本，请在 App 中修正后提交。"
        })

    def handle_sample(self):
        form = self.read_multipart()
        language = read_text_field(form, "language", "zh")
        corrected_text = read_text_field(form, "corrected_text", "")
        transcription_id = read_text_field(form, "transcription_id", "")
        audio_item = form["audio"] if "audio" in form else None
        if audio_item is None or not getattr(audio_item, "filename", None):
            self.send_json(400, {"error": "audio_required"})
            return
        if not corrected_text.strip():
            self.send_json(400, {"error": "corrected_text_required"})
            return

        sample_id = "sample_" + timestamp()
        target_dir = SAMPLES_DIR / language / sample_id
        target_dir.mkdir(parents=True, exist_ok=True)
        audio_path = target_dir / safe_name(audio_item.filename)
        save_upload(audio_item, audio_path)
        metadata = {
            "sample_id": sample_id,
            "language": language,
            "corrected_text": corrected_text,
            "transcription_id": transcription_id,
            "local_model_version": read_text_field(form, "local_model_version", ""),
            "audio_file": audio_path.name,
            "created_at": datetime.utcnow().isoformat(timespec="seconds") + "Z",
        }
        (target_dir / "metadata.json").write_text(json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8")
        self.send_json(200, {"sample_id": sample_id, "status": "accepted"})

    def handle_latest_model(self, query):
        language = parse_qs(query).get("language", ["zh"])[0]
        model = pick_model(language)
        if model is None:
            self.send_json(404, {"error": "model_not_found"})
            return

        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(model.stat().st_size))
        self.send_header("Content-Disposition", f'attachment; filename="{model.name}"')
        self.end_headers()
        with model.open("rb") as handle:
            shutil.copyfileobj(handle, self.wfile)

    def read_multipart(self):
        content_type = self.headers.get("Content-Type", "")
        if "multipart/form-data" not in content_type:
            self.send_json(400, {"error": "multipart_required"})
            raise ValueError("multipart/form-data required")
        return cgi.FieldStorage(
            fp=self.rfile,
            headers=self.headers,
            environ={
                "REQUEST_METHOD": "POST",
                "CONTENT_TYPE": content_type,
            },
        )

    def send_json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def read_text_field(form, name, default):
    if name not in form:
        return default
    value = form[name].value
    if isinstance(value, bytes):
        return value.decode("utf-8")
    return str(value)


def save_upload(item, target):
    with target.open("wb") as output:
        shutil.copyfileobj(item.file, output)


def safe_name(name):
    return Path(name).name.replace("\\", "_").replace("/", "_")


def timestamp():
    return datetime.utcnow().strftime("%Y%m%d%H%M%S%f")


def pick_model(language):
    android_candidates = []
    if ANDROID_MODELS_DIR.exists():
        android_candidates.extend(ANDROID_MODELS_DIR.glob(f"*{language}*.gguf"))
        android_candidates.extend(ANDROID_MODELS_DIR.glob(f"*{language}*.bin"))
        android_candidates.extend(ANDROID_MODELS_DIR.glob("*.gguf"))
        android_candidates.extend(ANDROID_MODELS_DIR.glob("*.bin"))
    android_candidates.extend(MODELS_DIR.glob(f"*{language}*.gguf"))
    android_candidates.extend(MODELS_DIR.glob(f"*{language}*.bin"))
    android_candidates.extend(MODELS_DIR.glob("*.gguf"))
    android_candidates.extend(MODELS_DIR.glob("*.bin"))
    if android_candidates:
        return sorted(android_candidates)[0]

    return None


def main():
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    server = ThreadingHTTPServer(("0.0.0.0", 8000), SpeechTuningHandler)
    print("Speech Tuning mock server listening on http://0.0.0.0:8000")
    print("Android emulator server URL: http://10.0.2.2:8000")
    server.serve_forever()


if __name__ == "__main__":
    main()
