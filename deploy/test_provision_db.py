import tempfile
import unittest
from pathlib import Path

from provision_db import SERVICES, generate


class IsolationTest(unittest.TestCase):
    def test_per_service_grants(self):
        for local in (True, False):
            with tempfile.TemporaryDirectory() as tmp:
                out = Path(tmp) / "db-private"
                generate(out, local)
                with self.assertRaises(FileExistsError):
                    generate(out, local)
                sql = (out / "init.sql").read_text()
                self.assertNotIn("ON *.*", sql)
                self.assertNotIn("GRANT OPTION", sql)
                self.assertEqual(sql.count("GRANT "), len(SERVICES) * (2 if local else 1))
                self.assertEqual("'" + "%" + "'" in sql, not local)
                passwords = set()
                for service in SERVICES:
                    data = dict(line.split("=", 1) for line in (out / (service + ".env")).read_text().splitlines())
                    self.assertEqual(data["DB_USERNAME"], "svc_" + service)
                    passwords.add(data["DB_PASSWORD"])
                    grants = [line for line in sql.splitlines() if line.startswith("GRANT ")
                              and "TO 'svc_" + service + "'@" in line]
                    self.assertEqual(len(grants), 2 if local else 1)
                    self.assertTrue(all("ON `saas" + chr(92) + "_" + service + "`.*" in line for line in grants))
                self.assertEqual(len(passwords), len(SERVICES))


if __name__ == "__main__":
    unittest.main()
