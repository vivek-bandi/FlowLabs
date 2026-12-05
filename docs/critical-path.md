# Explaining a recorded parallel run

GET /api/v2/runs/{id}/analysis returns analysisVersion 1 for a format 2 run, including after deletion of its source. Computation uses only the immutable trace. There is no schema migration. Format 1 runs retain their original event inspector.

Each interval joins a node entry to its terminal event by instance ID. Its duration is elapsed virtual time, including time spent before cancellation. In completion order, the length through an instance is its duration plus the maximum length through any causal predecessor (zero at Start). Walking back from the terminal success or failure through every maximum-length predecessor identifies all critical instances, including ties and zero-duration milestones. Cancelled siblings appear in the timeline and do not contribute to the path to failure. Unentered work has no interval. The calculation is linear in executed instances and causal links.

Join slack is local to that join. It is release time minus the recorded arrival time of a named branch. Every branch with zero slack determined release, including ties. A critical path is global to the terminal outcome; a branch can determine an inner join while an outer branch determines the total run time. The analysis uses snapshot labels, recorded branch paths, and event sequence numbers for navigation.
