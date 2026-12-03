"""Run the demo follow-up workflow over HTTP using only Python's standard library."""

import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
import json
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


class Api:
    def __init__(self, base_url, password):
        self.base_url = base_url.rstrip('/')
        self.password = password

    def request(self, path, user=None, data=None):
        headers = {'Accept': 'application/json'}
        if user:
            credential = base64.b64encode(f'{user}:{self.password}'.encode()).decode()
            headers['Authorization'] = f'Basic {credential}'
        if data is not None:
            headers['Content-Type'] = 'application/json'
        body = json.dumps(data, ensure_ascii=False).encode() if data is not None else None
        req = Request(self.base_url + '/api' + path, data=body, headers=headers)
        try:
            with urlopen(req, timeout=10) as response:
                return response.status, json.load(response)
        except HTTPError as error:
            payload = error.read().decode(errors='replace')
            try:
                return error.code, json.loads(payload)
            except json.JSONDecodeError:
                return error.code, payload[:200]

    def expect(self, expected, path, user=None, data=None):
        status, result = self.request(path, user, data)
        if isinstance(expected, int):
            expected = (expected,)
        assert status in expected, f'{user} {path}: got HTTP {status}, expected {expected}, body={result}'
        return result


def wait_until_ready(api):
    last = 'no response'
    for _ in range(45):
        try:
            status, result = api.request('/me', 'doctor1')
            if status == 200 and result['role'] == 'DOCTOR':
                return
            last = f'HTTP {status}: {result}'
        except (URLError, TimeoutError, ConnectionError) as error:
            last = str(error)
        time.sleep(2)
    raise RuntimeError(f'API did not become ready: {last}')


def verify(api):
    api.expect(401, '/me')
    assert api.expect(200, '/me', 'admin')['role'] == 'ADMIN'
    accessible = api.expect(200, '/patients', 'doctor1')
    assert accessible
    patient_id = accessible[0]['id']
    payload = {
        'patientId': patient_id,
        'topic': '自动验证随访流程',
        'dueDate': (date.today() + timedelta(days=7)).isoformat(),
    }
    api.expect(403, '/follow-ups', 'admin', payload)
    created = api.expect((200, 201), '/follow-ups', 'doctor1', payload)
    assert created['status'] == 'SCHEDULED'
    path = f'/follow-ups/{created["id"]}'
    assigned_patient = next(
        user for user in ('patient1', 'patient2')
        if any(row['id'] == created['id'] for row in api.expect(200, '/follow-ups', user))
    )
    other_patient = 'patient2' if assigned_patient == 'patient1' else 'patient1'
    api.expect((403, 404), path, other_patient)
    api.expect((403, 404), path, 'doctor2')
    api.expect(409, path + '/complete', 'doctor1', {'version': created['version'], 'note': '流程核对'})
    submission = {'version': created['version'], 'note': '演示备注已提交'}
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda _: api.request(path + '/submit', assigned_patient, submission), range(2)))
    assert sorted(status for status, _ in results) == [200, 409], results
    submitted = api.expect(200, path, 'doctor1')
    assert submitted['status'] == 'SUBMITTED'
    assert submitted['version'] == created['version'] + 1
    completed = api.expect(200, path + '/complete', 'doctor1', {
        'version': submitted['version'], 'note': '演示记录复核完成',
    })
    assert completed['status'] == 'COMPLETED'
    admin_view = api.expect(200, path, 'admin')
    assert admin_view['version'] == submitted['version'] + 1
    assert len(admin_view['events']) == 3, admin_view
    now = datetime.now(timezone.utc)
    for event in admin_view['events']:
        event_at = datetime.fromisoformat(event['createdAt'].replace('Z', '+00:00'))
        assert abs(now - event_at) < timedelta(minutes=3), f'Unexpected audit time: {event}'
    print('PASS: role ownership, allowed transitions, concurrent write, audit trail')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--base-url', default='http://127.0.0.1:8080')
    parser.add_argument('--password', default='demo-local')
    args = parser.parse_args()
    api = Api(args.base_url, args.password)
    wait_until_ready(api)
    verify(api)
