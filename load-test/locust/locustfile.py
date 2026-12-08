"""Read-only smoke and opt-in Orchestrator workloads for the GRE test stack."""

import json
import os
from collections import deque
from itertools import cycle
from random import uniform
from time import perf_counter
from uuid import uuid4

from gevent import sleep
from locust import HttpUser, between, events, task
from locust.exception import StopUser
from locust.runners import LocalRunner


LOGIN_IDS = cycle(
    login_id.strip()
    for login_id in os.getenv(
        "GRE_LOCUST_LOGIN_IDS", "load-test-vu1,load-test-vu2,load-test-vu3"
    ).split(",")
    if login_id.strip()
)
TERMINAL_STATUSES = {"COMPLETED", "FAILED", "CANCELLED"}
RUN_TIMEOUT_SECONDS = 180


def read_case_fixtures():
    fixtures = json.loads(os.getenv("GRE_LOCUST_CASES", "[]"))
    if not isinstance(fixtures, list):
        raise ValueError("GRE_LOCUST_CASES must be a JSON array")

    case_ids = set()
    for fixture in fixtures:
        login_id = fixture.get("loginId") if isinstance(fixture, dict) else None
        case_id = fixture.get("caseId") if isinstance(fixture, dict) else None
        if not isinstance(login_id, str) or not login_id.strip():
            raise ValueError("Each GRE_LOCUST_CASES entry needs a loginId")
        if type(case_id) is not int or case_id < 1 or case_id in case_ids:
            raise ValueError("Each GRE_LOCUST_CASES entry needs a unique positive caseId")
        case_ids.add(case_id)
    return deque(fixtures)


def response_object(response, expected_status):
    if response.status_code != expected_status:
        response.failure(f"Expected HTTP {expected_status}, got {response.status_code}")
        return None
    try:
        data = response.json()
    except ValueError:
        response.failure("Response is not valid JSON")
        return None
    if not isinstance(data, dict):
        response.failure("Expected a JSON object")
        return None
    return data


class GreUser(HttpUser):
    abstract = True
    wait_time = between(1, 3)

    def login(self, login_id):
        with self.client.post(
            "/api/dev/test-login",
            json={"loginId": login_id},
            timeout=10,
            catch_response=True,
        ) as response:
            logged_in = response.status_code == 204 and self.client.cookies.get("JSESSIONID")
            if not logged_in:
                response.failure(f"Test login did not issue a session (HTTP {response.status_code})")
        if not logged_in:
            raise StopUser()


class ReadOnlyUser(GreUser):
    def on_start(self):
        login_id = next(LOGIN_IDS, None)
        if login_id is None:
            raise ValueError("Set at least one GRE_LOCUST_LOGIN_IDS account")
        self.login(login_id)

    @task
    def list_cases(self):
        with self.client.get(
            "/api/cases",
            params={"page": 0, "size": 20},
            name="/api/cases",
            timeout=10,
            catch_response=True,
        ) as response:
            data = response_object(response, 200)
            if data is not None and not isinstance(data.get("cases"), list):
                response.failure("Expected a cases array")


class RunUser(GreUser):
    fixtures = None

    def on_start(self):
        if os.getenv("GRE_LOCUST_RUNS_ENABLED") != "true":
            raise ValueError("Set GRE_LOCUST_RUNS_ENABLED=true to run the write scenario")
        if not isinstance(self.environment.runner, LocalRunner):
            raise ValueError("RunUser requires one Locust process for unique case assignment")
        if type(self).fixtures is None:
            type(self).fixtures = read_case_fixtures()
        if not self.fixtures:
            raise ValueError("Provide one distinct test case per RunUser in GRE_LOCUST_CASES")
        fixture = self.fixtures.popleft()
        self.case_id = fixture["caseId"]
        self.login(fixture["loginId"])

    @task
    def submit_and_follow_run(self):
        started = perf_counter()
        with self.client.post(
            f"/api/cases/{self.case_id}/runs",
            name="/api/cases/{caseId}/runs",
            json={
                "requestKey": str(uuid4()),
                "requirement": "테스트 구매의 환불 가능 여부와 필요한 증빙을 검토해 주세요.",
            },
            timeout=15,
            catch_response=True,
        ) as response:
            data = response_object(response, 202)
            if data is None:
                run_id = None
            else:
                run_id = data.get("runId")
                if type(run_id) is not int or run_id < 1:
                    response.failure("Accepted response did not contain a valid runId")
                    run_id = None
        if run_id is None:
            raise StopUser()

        outcome = self.follow_run(run_id, started + RUN_TIMEOUT_SECONDS)
        self.environment.events.request.fire(
            request_type="RUN",
            name="Orchestrator end-to-end",
            response_time=(perf_counter() - started) * 1000,
            response_length=0,
            exception=None if outcome == "COMPLETED" else RuntimeError(outcome),
        )
        if outcome in {"TIMEOUT", "STATUS_REQUEST_FAILED"}:
            raise StopUser()

    def follow_run(self, run_id, deadline):
        while (remaining := deadline - perf_counter()) > 0:
            with self.client.get(
                f"/api/orchestrator-runs/{run_id}",
                name="/api/orchestrator-runs/{runId}",
                timeout=min(10, remaining),
                catch_response=True,
            ) as response:
                data = response_object(response, 200)
                if data is None:
                    return "STATUS_REQUEST_FAILED"
                status = data.get("status")
                if status in TERMINAL_STATUSES:
                    return status
                if status not in {"PENDING", "PROCESSING"}:
                    response.failure("Unexpected Run status")
                    return "STATUS_REQUEST_FAILED"
            remaining = deadline - perf_counter()
            if remaining > 0:
                sleep(min(remaining, uniform(2, 4)))
        return "TIMEOUT"


@events.test_start.add_listener
def reset_run_fixtures(environment, **kwargs):
    RunUser.fixtures = None
